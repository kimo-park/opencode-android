#!/usr/bin/env bun
/**
 * build-app-archive.ts — build the OpenCode web UI archive standalone.
 *
 * Runs the same pipeline as build-android.ts's web-UI step (packages/app `vite build`
 * via script/app-assets.ts) but writes the archive to a standalone .bin file, so the
 * memory-heavy UI build can be run/retried independently of the server bundle build.
 *
 * Usage (from packages/cli):
 *   OPENCODE_CHANNEL=latest OPENCODE_VERSION=2.4.4 \
 *     bun run script/build-app-archive.ts --out=.cache/bun-app-archive-android.bin
 *
 * Then: OPENCODE_APP_ARCHIVE=.cache/bun-app-archive-android.bin bun run script/build-android.ts ...
 */
import { buildAppArchive } from "./app-assets"

const out = process.argv.find((a) => a.startsWith("--out="))?.slice("--out=".length) ?? ".cache/bun-app-archive-android.bin"
const channel = process.env.OPENCODE_CHANNEL ?? "latest"
const version = process.env.OPENCODE_VERSION ?? "0.0.0-android"

const t0 = Date.now()
console.log(`building web UI archive (channel=${channel} version=${version})…`)
const bytes = await buildAppArchive(channel, version, {})
await Bun.write(out, bytes)
console.log(`archive written to ${out} (${bytes.length} bytes, ${((Date.now() - t0) / 1000).toFixed(0)}s)`)