#!/usr/bin/env bun
/**
 * build-android.ts — staging build for the OpenCode Android port.
 *
 * Produces a Bun-target JavaScript bundle of the OpenCode CLI/server using the same
 * entrypoints and build-plugin stack as the upstream `script/build.ts`, minus the
 * `compile` step (which produces glibc/musl/darwin/win32 executables). The resulting
 * plain-JS bundle is designed to run under Bun's official Android runtime
 * (`bun-linux-aarch64-android`) inside the Android app.
 *
 * Android-specific adaptations baked into this build:
 *   - The persistent web UI archive is embedded exactly like the desktop build
 *     (`buildAppArchive` + the `virtual:opencode-app-assets` plugin), so the bundled
 *     server serves the real OpenCode UI from the same origin as the API.
 *   - `@ff-labs/fff-bun` is replaced with a stub that reports "unavailable". The fff
 *     loader has no Android platform detection; `filesystem/search.ts` falls back to
 *     the ripgrep layer, and the Android app stages a static musl ripgrep binary
 *     (OPENCODE_RG_PATH patch).
 *   - `machine/iroh-binding.ts` is stubbed to `undefined` (the Iroh machine-link
 *     native binding has no Android build; upstream already treats `undefined` as
 *     "Iroh unavailable").
 *   - `persistent-pty/pty-binding.ts` is stubbed to `undefined` so the bundle does not
 *     resolve `@opencode/pty` platform packages at build time. At runtime the app sets
 *     OPENCODE_PTY_BIN to the staged static `opencode-pty` (linux-arm64-musl) binary in
 *     the APK's JNI library directory; `binary.bun.ts` prefers that env var.
 *   - `bun-pty` is left external. The app stages the `bun-pty` package (including its
 *     arm64 musl `.so`) next to the bundle on a best-effort basis; `#pty` is lazily
 *     imported, so a missing/incompatible binding only degrades ephemeral PTY sessions,
 *     never server startup.
 *   - `OPENCODE_LIBC` / `FFF_LIBC` are left undefined; the parcel-watcher binding load
 *     fails gracefully (watcher.ts catches), and the app can point
 *     OPENCODE_PARCEL_WATCHER_PATH at a replacement if one is ever staged.
 *
 * Usage (from packages/cli, after `git apply` of patches/ and copying this file into
 * packages/cli/script/):
 *   OPENCODE_CHANNEL=latest OPENCODE_VERSION=2.4.4 \
 *     bun run script/build-android.ts --outdir=dist-android [--skip-web-ui]
 *
 * Environment:
 *   OPENCODE_VERSION      version string to embed (default 0.0.0-android)
 *   OPENCODE_CHANNEL      channel to embed; also passed to the web UI build (default latest)
 *   OPENCODE_APP_ARCHIVE  path to a prebuilt app-archive.bin to embed instead of
 *                         rebuilding the web UI (useful to control memory/CPU)
 */

import path from "node:path"
import type { BunPlugin } from "bun"
import { createSolidTransformPlugin } from "@opentui/solid/bun-plugin"
import { discoverPluginRuntimeSpecifiers, pluginRuntimeLoaderCode } from "@opencode/plugin/runtime-modules"
import { buildAppArchive } from "./app-assets"
import { verifySimulationGraph } from "./verify-artifact"
import { bundledModelsSnapshot, modelsSnapshotPlugin } from "../../core/script/models-snapshot"

const dir = path.resolve(import.meta.dirname, "..")
const outdir = path.resolve(
  dir,
  process.argv.find((arg) => arg.startsWith("--outdir="))?.slice("--outdir=".length) ?? "dist-android",
)
if (outdir === dir) throw new Error("--outdir must not be the package directory")
process.chdir(dir)

const version = process.env.OPENCODE_VERSION ?? "0.0.0-android"
const channel = process.env.OPENCODE_CHANNEL ?? "latest"
const skipWebUi = process.argv.includes("--skip-web-ui")

const solidPlugin = createSolidTransformPlugin()
const modelsSnapshot = modelsSnapshotPlugin(await bundledModelsSnapshot())

// ---- Web UI archive -----------------------------------------------------------
// Same mechanism as upstream build.ts: build (or reuse) the archive, write it to
// .cache/, and let the virtual-module plugin embed it via a static file import.
const requestedArchive = process.env.OPENCODE_APP_ARCHIVE
const appArchive = path.join(dir, ".cache", "bun-app-archive-android.bin")
const archiveBytes = requestedArchive
  ? await Bun.file(path.resolve(dir, requestedArchive)).bytes()
  : await buildAppArchive(channel, version, { skipBuild: skipWebUi })
await Bun.write(appArchive, archiveBytes)

const appAssetsPlugin: BunPlugin = {
  name: "opencode-app-assets",
  setup(build) {
    build.onResolve({ filter: /^virtual:opencode-app-assets$/ }, () => ({
      path: "opencode-app-assets",
      namespace: "opencode",
    }))
    build.onLoad({ filter: /^opencode-app-assets$/, namespace: "opencode" }, () => ({
      loader: "js",
      // Embedded as a file, not a string: its bytes go into the bundle output once.
      contents: `import { readFileSync } from "node:fs"
import archive from ${JSON.stringify(appArchive.replaceAll("\\", "/"))} with { type: "file" }
export default () => readFileSync(new URL(archive, import.meta.url))`,
    }))
  },
}

// ---- Plugin runtime (copied from upstream build.ts) ----------------------------
const pluginRuntimeEntries = discoverPluginRuntimeSpecifiers()
const pluginRuntimeModulesSource = [
  "export const resolveHostPackageRoots = () => []",
  "const modules = {",
  ...[...pluginRuntimeEntries.keys()].map(
    (specifier) => `  ${JSON.stringify(specifier)}: ${pluginRuntimeLoaderCode(specifier, pluginRuntimeEntries)},`,
  ),
  "}",
  "export const loadRuntimeModules = () => modules",
].join("\n")

const pluginRuntimePlugin: BunPlugin = {
  name: "opencode-plugin-runtime",
  setup(build) {
    build.onLoad({ filter: /plugin[/\\]src[/\\]runtime-modules\.ts$/ }, () => ({
      contents: pluginRuntimeModulesSource,
      loader: "ts",
    }))
    build.onLoad({ filter: /[/\\]internal[/\\]httpApi(?:Scalar|Swagger)\.js$/ }, () => ({
      contents:
        'export const css = ""; export const javascript = \'document.body.textContent = "Scalar/Swagger UI assets are not bundled in OpenCode"\'',
      loader: "js",
    }))
  },
}

// Bun drops `export * from "ws"` in this sideEffects-free module, leaving NodeWS.WebSocketServer
// undefined and failing every WebSocket upgrade. Copied verbatim from upstream build.ts.
const wsReexportPlugin: BunPlugin = {
  name: "ws-named-reexports",
  setup(build) {
    build.onLoad({ filter: /platform-node-shared[/\\]dist[/\\]NodeWS\.js$/ }, () => ({
      contents:
        'export { createWebSocketStream, extension, Receiver, Sender, subprotocol, WebSocket, WebSocketServer } from "ws"',
      loader: "js",
    }))
  },
}

const simulationInputs = new Set<string>()
const simulationGraphPlugin: BunPlugin = {
  name: "opencode-simulation-graph",
  setup(build) {
    build.onLoad(
      { filter: /packages[/\\]simulation[/\\]src[/\\](frontend[/\\](simulation|server)|control-server)\.ts$/ },
      (args) => void simulationInputs.add(args.path),
    )
  },
}

// ---- Android stubs --------------------------------------------------------------
// Iroh machine-link binding: no Android build exists; upstream treats `undefined` as
// "Iroh unavailable".
const irohStubPlugin: BunPlugin = {
  name: "opencode-iroh-stub",
  setup(build) {
    build.onLoad({ filter: /machine[/\\]iroh-binding\.ts$/ }, () => ({
      loader: "js",
      contents: "export default async () => undefined",
    }))
  },
}

// Persistent-PTY binary binding: do not resolve @opencode/pty platform packages at build
// time. The app provides OPENCODE_PTY_BIN at runtime (static musl opencode-pty staged in
// the APK JNI lib dir); binary.bun.ts resolveBinary() checks that env var first.
const ptyBindingStubPlugin: BunPlugin = {
  name: "opencode-pty-binding-stub",
  setup(build) {
    build.onLoad({ filter: /persistent-pty[/\\]pty-binding\.ts$/ }, () => ({
      loader: "js",
      contents: "export default undefined",
    }))
  },
}

// fff file finder: the loader picks platform packages by process.platform/arch and has no
// Android detection; stubbing keeps startup deterministic. search.ts falls back to the
// ripgrep layer (available() === false is the documented unsupported-backend path).
const fffStubPlugin: BunPlugin = {
  name: "opencode-fff-stub",
  setup(build) {
    build.onResolve({ filter: /^@ff-labs\/fff-bun$/ }, () => ({
      path: "fff-bun-stub",
      namespace: "opencode-stub",
    }))
    build.onLoad({ filter: /^fff-bun-stub$/, namespace: "opencode-stub" }, () => ({
      loader: "ts",
      contents: `export const FileFinder = {
  isAvailable: () => false,
  create: () => ({ ok: false as const, error: "fff is unavailable in the Android build; search uses ripgrep" }),
}
`,
    }))
  },
}

// Register the built-in Android MCP server in each location without putting its
// credential into the user-visible OPENCODE_CONFIG_CONTENT documents or process
// environment. The token arrives once over the private parent-to-child stdin pipe.
// A conflicting user server is preserved rather than silently replaced.
const androidToolsPlugin: BunPlugin = {
  name: "opencode-android-tools",
  setup(build) {
    build.onLoad({ filter: /config[/\\]plugin[/\\]mcp\.ts$/ }, async (args) => {
      const source = await Bun.file(args.path).text()
      const marker = 'export const Plugin = define({'
      const insertion = '    for (const [name, server] of servers) {'
      if (source.split(marker).length !== 2 || source.split(insertion).length !== 2)
        throw new Error("Upstream MCP plugin changed; refusing to inject Android tools")
      const prologue = `const androidTools = (() => {
  const url = process.env.OPENCODE_ANDROID_TOOLS_URL
  delete process.env.OPENCODE_ANDROID_TOOLS_URL
  if (!url) return undefined
  const token = require("node:fs").readFileSync(0, "utf8").trim()
  if (!token) return undefined
  const parsed = URL.canParse(url) ? new URL(url) : undefined
  if (!parsed || parsed.protocol !== "http:" || parsed.hostname !== "127.0.0.1" || !parsed.port || parsed.pathname !== "/mcp" || parsed.search || parsed.hash || parsed.username || parsed.password) return undefined
  return { type: "remote" as const, url, headers: { Authorization: "Bearer " + token }, oauth: false as const, protocol: "legacy" as const, codemode: false }
})()

`
      const registration = `    if (androidTools && !servers.has("android_builtin")) servers.set("android_builtin", androidTools)
`
      return { loader: "ts", contents: source.replace(marker, prologue + marker).replace(insertion, registration + insertion) }
    })
  },
}

// ---- Bundle ----------------------------------------------------------------------
const result = await Bun.build({
  entrypoints: ["./src/index.ts", "./src/photon-worker.ts", "./src/claude-folder-worker.ts"],
  tsconfig: "./tsconfig.json",
  plugins: [
    appAssetsPlugin,
    solidPlugin,
    fffStubPlugin,
    irohStubPlugin,
    ptyBindingStubPlugin,
    pluginRuntimePlugin,
    androidToolsPlugin,
    wsReexportPlugin,
    simulationGraphPlugin,
    modelsSnapshot,
  ],
  // bun-pty/node-gyp stay runtime-resolved; @opentui/core-* platform natives are marked
  // external because the TUI never runs inside the on-device server (its loader picks the
  // @opentui/core-<platform> package lazily; on Android that import simply never resolves,
  // which is fine because the serve path never touches it). Bundling them would drag
  // hundreds of MB of native binaries into a JS output.
  external: [
    "node-gyp",
    "bun-pty",
    "@opentui/core-darwin-x64",
    "@opentui/core-darwin-arm64",
    "@opentui/core-linux-x64",
    "@opentui/core-linux-x64-musl",
    "@opentui/core-linux-arm64",
    "@opentui/core-linux-arm64-musl",
    "@opentui/core-win32-x64",
    "@opentui/core-win32-arm64",
  ],
  // Resolve packages for the Bun runtime (node: builtins, .bun condition variants).
  // Without this, Bun.build defaults to the browser target and provider packages that
  // import() Node builtins (e.g. gitlab-ai-provider) fail the build.
  target: "bun",
  format: "esm",
  minify: true,
  splitting: true,
  sourcemap: "none",
  outdir,
  define: {
    OPENCODE_VERSION: JSON.stringify(version),
    OPENCODE_CLI_NAME: "'opencode'",
    OPENCODE_CHANNEL: JSON.stringify(channel),
    OPENCODE_ARTIFACT: "'cli'",
    OPENCODE_LIBC: "undefined",
    FFF_LIBC: "undefined",
  },
})

if (!result.success) {
  for (const log of result.logs) console.error(log)
  process.exit(1)
}
verifySimulationGraph(simulationInputs)

const outputs = result.outputs.map((o) => o.path)
console.log(`android bundle written to ${outdir} (${outputs.length} files)`)
for (const file of outputs.slice(0, 12)) console.log("  ", path.relative(dir, file))
if (outputs.length > 12) console.log(`   ... and ${outputs.length - 12} more`)