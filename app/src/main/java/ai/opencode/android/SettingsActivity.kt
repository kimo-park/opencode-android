package ai.opencode.android

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.text.format.Formatter
import java.io.File
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import ai.opencode.android.util.LogRedactor
import ai.opencode.android.util.Diagnostics
import ai.opencode.android.server.OcServerService
import ai.opencode.android.server.LinuxCleanup
import ai.opencode.android.server.LinuxInstallCoordinator
import ai.opencode.android.server.ServerConfig
import ai.opencode.android.server.ServerConstants
import ai.opencode.android.server.ServerState

/**
 * Deliberately utilitarian settings screen (built programmatically, no XML layout):
 * port, autostart, seccomp shim toggle, password rotation, server control, live log
 * tail, and the two runtime-permission shortcuts (notifications, all-files access).
 *
 * The product UI lives in the WebView; this screen only exists for things the web UI
 * cannot do from inside a sandboxed page.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var config: ServerConfig
    private lateinit var statusText: TextView
    private lateinit var logText: TextView
    private lateinit var portInput: EditText
    private lateinit var passwordView: TextView
    private var linuxStatusText: TextView? = null
    private var linuxInstallButton: Button? = null
    private var linuxCancelButton: Button? = null
    private var linuxShellButton: Button? = null
    private var linuxDnsButton: Button? = null
    private var linuxTestButton: Button? = null
    private var linuxCleanupButton: Button? = null
    private var goalInput: EditText? = null

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1500)
        }
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ServerConfig.get(this)
        title = getString(R.string.settings_title)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        // ---- Status ----
        statusText = TextView(this).apply {
            textSize = 14f
            setPadding(0, 8, 0, 24)
        }
        root.addView(statusText)
        root.addView(TextView(this).apply {
            val nativeDir = File(applicationInfo.nativeLibraryDir)
            fun present(name: String) = if (File(nativeDir, name).isFile) "present" else "missing"
            text = "Available storage: ${Formatter.formatFileSize(this@SettingsActivity, filesDir.usableSpace)}\n" +
                "Bundled runtime: ${present("libocbun.so")} · Git: ${present("libocgit.so")} · search: ${present("libocrg.so")}\n" +
                "Presence does not guarantee a tool will run. Logs are filtered but may still contain private information."
            textSize = 12f
            setPadding(0, 0, 0, 16)
        })

        // ---- Port + apply ----
        portInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(config.port.toString())
            hint = getString(R.string.settings_port)
        }
        root.addView(labeledRow(getString(R.string.settings_port), portInput))
        root.addView(buttonRow(getString(R.string.settings_restart)) {
            config.port = portInput.text.toString().toIntOrNull() ?: ServerConfig.DEFAULT_PORT
            // ServerConfig.port normalizes (1024..65535, else default); echo the
            // effective value so the field never shows a port that was rejected.
            portInput.setText(config.port.toString())
            OcServerService.start(this, OcServerService.ACTION_RESTART)
        })

        // ---- Autostart ----
        root.addView(
            switchRow(
                getString(R.string.settings_autostart),
                config.autoStart,
                getString(R.string.settings_autostart_desc),
            ) { on -> config.autoStart = on },
        )

        // The opt-in only changes the next server launch; it never edits user config files.
        root.addView(
            switchRow(
                getString(R.string.settings_extended_context),
                config.extendedContext,
                getString(R.string.settings_extended_context_desc),
            ) { on -> config.extendedContext = on },
        )

        root.addView(
            switchRow(
                getString(R.string.settings_searchable_history),
                config.searchableHistory,
                getString(R.string.settings_searchable_history_desc),
            ) { on -> config.searchableHistory = on },
        )

        // Opt-in project goal/brief, injected into new sessions as instructions.
        root.addView(TextView(this).apply {
            text = "Project goal (for new sessions)"
            textSize = 15f
            setPadding(0, 24, 0, 8)
        })
        goalInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            hint = "Example: Build a static website for X; prefer simple tools; always run tests before finishing."
            setText(config.projectGoal)
        }
        root.addView(goalInput!!)
        root.addView(
            switchRow(
                "Inject project goal into new sessions",
                config.projectGoalEnabled,
                "Your text is added to new OpenCode sessions as instructions after a server restart. Existing sessions are not edited.",
            ) { on -> config.projectGoalEnabled = on },
        )
        root.addView(buttonRow("Save project goal") {
            config.projectGoal = goalInput?.text?.toString().orEmpty()
            android.widget.Toast.makeText(this, "Saved. Applies to new sessions after a server restart.", android.widget.Toast.LENGTH_LONG).show()
        })

        // Linux remains experimental and is hidden in builds without the native components.
        val nativeDir = File(applicationInfo.nativeLibraryDir)
        if (android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a") &&
            listOf("libproot.so", "libproot-loader.so", "liboclinuxshell.so").all { File(nativeDir, it).isFile }
        ) {
            root.addView(TextView(this).apply {
                text = "Linux environment (preview)"
                textSize = 15f
                setPadding(0, 24, 0, 8)
            })
            linuxStatusText = TextView(this).also { root.addView(it) }
            linuxInstallButton = button("Prepare Linux base") {
                val installer = OcServerService.linuxInstaller()
                if (installer == null || OcServerService.controller(this)?.status()?.state != ServerState.RUNNING) {
                    android.widget.Toast.makeText(this, "Start the OpenCode server first", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Download Linux base?")
                        .setMessage("This downloads about 30 MB from Ubuntu and extracts roughly 100 MB into OpenCode's private storage. At least 512 MB free is required. Future tools use more space and data.\n\nLinux programs run with OpenCode's Android app permissions; this is not a security sandbox. Only install software you trust. Downloading the base does not enable Linux commands. Compatibility, networking and package installation vary by device.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Download") { _, _ ->
                            if (!installer.startApproved()) android.widget.Toast.makeText(this, "Could not start installation", android.widget.Toast.LENGTH_LONG).show()
                            refresh()
                        }.show()
                }
            }.also { root.addView(it) }
            linuxCancelButton = button("Cancel Linux download") {
                OcServerService.linuxInstaller()?.cancel()
                refresh()
            }.also { root.addView(it) }
            linuxShellButton = button("Linux shell") {
                val enabling = !config.linuxEnabled
                AlertDialog.Builder(this)
                    .setTitle(if (enabling) "Enable Linux commands?" else "Turn Linux commands off?")
                    .setMessage(if (enabling)
                        "The Linux shell will be used as the default after the next server restart if its startup check passes. User or project shell settings may take precedence. If the check fails, OpenCode uses its Android shell instead.\n\nCommands and downloaded software run with OpenCode's Android permissions, not in a security sandbox. They can access the default workspace and shared storage if all-files access was granted. Other locations may not be available. Trust the programs you run. The Ubuntu base configures package repositories over HTTP, so package requests may be visible on the network; signed APT metadata protects authenticity, not privacy."
                    else
                        "This takes effect after the next server restart. Existing commands may continue until they finish. Direct Linux DNS will also be turned off for future launches.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(if (enabling) "Enable" else "Turn off") { _, _ ->
                        config.linuxEnabled = enabling
                        if (!enabling) config.linuxDirectDns = false
                        refresh()
                    }.show()
            }.also { root.addView(it) }
            linuxDnsButton = button("Linux DNS") {
                val enabling = !config.linuxDirectDns
                AlertDialog.Builder(this)
                    .setTitle(if (enabling) "Allow direct Linux DNS?" else "Turn direct Linux DNS off?")
                    .setMessage(if (enabling)
                        "Linux will send DNS requests directly to servers reported by the network. These requests may bypass Android Private DNS or VPN DNS protections, and network operators or DNS providers may see queried names. The server list follows network changes when possible; if an update fails, an older server may be used until restart. No public DNS fallback is added. If you do not allow this, Linux hostname lookups may fail; network access by IP can still work.\n\nThis separate choice takes effect after the next server restart."
                    else
                        "This takes effect after the next server restart. Already running Linux commands may continue using their existing DNS configuration until they finish.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(if (enabling) "Allow direct DNS" else "Turn off") { _, _ ->
                        config.linuxDirectDns = enabling
                        refresh()
                    }.show()
            }.also { root.addView(it) }
            linuxTestButton = button("Test Linux shell") {
                val controller = OcServerService.controller(this)
                when {
                    controller == null -> android.widget.Toast.makeText(this, "Start the OpenCode server first, then test", android.widget.Toast.LENGTH_LONG).show()
                    !config.linuxEnabled -> android.widget.Toast.makeText(this, "Enable the Linux shell first, then test", android.widget.Toast.LENGTH_LONG).show()
                    else -> {
                        linuxTestButton?.isEnabled = false
                        android.widget.Toast.makeText(this, "Testing Linux shell…", android.widget.Toast.LENGTH_SHORT).show()
                        Thread {
                            val result = controller.probeLinuxLive()
                            handler.post {
                                AlertDialog.Builder(this)
                                    .setTitle("Linux shell test")
                                    .setMessage(result)
                                    .setPositiveButton("OK", null)
                                    .show()
                                refresh()
                            }
                        }.start()
                    }
                }
            }.also { root.addView(it) }
            linuxCleanupButton = button("Clean Linux temp & apt cache") {
                Thread {
                    val preview = LinuxCleanup.preview(filesDir)
                    handler.post {
                        AlertDialog.Builder(this)
                            .setTitle("Clean Linux temp and APT cache?")
                            .setMessage(
                                "Guest temp (/tmp): ${Formatter.formatFileSize(this, preview.tmpBytes)} in ${preview.tmpFiles} files\n" +
                                    "APT archives cache: ${Formatter.formatFileSize(this, preview.aptBytes)} in ${preview.aptFiles} files\n\n" +
                                    "Only these generated files are deleted. Your projects, installed programs and settings are kept. Running Linux commands may be interrupted if they use temp files."
                            )
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Clean up") { _, _ ->
                                Thread {
                                    val result = LinuxCleanup.clean(filesDir)
                                    handler.post {
                                        var msg = "Cleaned ${result.deletedFiles} files (${Formatter.formatFileSize(this, result.deletedBytes)})"
                                        if (result.failures > 0) msg += "; ${result.failures} could not be deleted"
                                        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                                        refresh()
                                    }
                                }.start()
                            }.show()
                    }
                }.start()
            }.also { root.addView(it) }
        }

        // ---- Shim ----
        root.addView(
            switchRow(
                getString(R.string.settings_shim),
                config.shimEnabled,
                getString(R.string.settings_shim_desc),
            ) { on -> config.shimEnabled = on },
        )

        // ---- Password ----
        passwordView = TextView(this).apply {
            text = "••••••••••••••••••••"
            textSize = 14f
        }
        root.addView(labeledRow(getString(R.string.settings_password), passwordView))
        root.addView(buttonRow(getString(R.string.settings_rotate)) {
            config.rotatePassword()
            passwordView.text = config.password
            OcServerService.start(this, OcServerService.ACTION_RESTART)
        })

        // ---- Server control ----
        root.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.settings_start)) { OcServerService.start(this@SettingsActivity) })
                addView(button(getString(R.string.settings_stop)) {
                    OcServerService.start(this@SettingsActivity, OcServerService.ACTION_STOP)
                })
            },
        )

        // ---- Permissions ----
        root.addView(buttonRow(getString(R.string.settings_notifications_open)) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        })
        root.addView(buttonRow(getString(R.string.settings_storage_open)) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                        .setData(Uri.parse("package:$packageName")),
                )
            }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        })

        // ---- Logs ----
        root.addView(TextView(this).apply {
            text = getString(R.string.settings_logs)
            textSize = 15f
            setPadding(0, 32, 0, 8)
        })
        root.addView(buttonRow(getString(R.string.settings_refresh_logs)) { refresh() })
        root.addView(buttonRow("Review and share diagnostics") {
            val report = Diagnostics.collect(this)
            AlertDialog.Builder(this).setTitle("Review diagnostics before sharing")
                .setMessage("Filtering is best effort and can miss secrets or private information. Review all content below; cancel if anything is sensitive. The chooser opens only after confirmation.\n\n" + report.preview())
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Share") { _, _ ->
                    runCatching { startActivity(Diagnostics.shareIntent(this, report)) }
                        .onFailure { android.widget.Toast.makeText(this, "Could not prepare diagnostics", android.widget.Toast.LENGTH_LONG).show() }
                }.show()
        })
        logText = TextView(this).apply {
            textSize = 10f
            setTextIsSelectable(true)
        }
        root.addView(logText)

        // ---- About ----
        root.addView(TextView(this).apply {
            text = getString(R.string.settings_version) + ": " + BuildConfig.VERSION_NAME +
                " (upstream opencode " + ServerConstants.UPSTREAM_VERSION + ")"
            textSize = 12f
            setPadding(0, 48, 0, 0)
        })

        handler.post(refreshRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshRunnable)
        super.onDestroy()
    }

    private fun refresh() {
        val controller = OcServerService.controller(this)
        val status = controller?.status()
        statusText.text = when (status?.state) {
            ServerState.RUNNING ->
                "RUNNING — http://127.0.0.1:${status.port} (pid ${status.pid}, up ${status.uptimeMillis / 1000}s)"
            ServerState.STARTING -> "STARTING…"
            ServerState.RESTARTING -> "RESTARTING… (attempt ${status?.restartCount ?: 0})"
            ServerState.FAILED -> "FAILED: ${LogRedactor.redact(status?.lastError.orEmpty(), config.password)}"
            else -> "STOPPED"
        }
        logText.text = LogRedactor.redact(controller?.logTail(120)?.ifEmpty { "(no log output yet)" } ?: "(no server running)", config.password)
        linuxStatusText?.let { label ->
            val installer = OcServerService.linuxInstaller()
            val installState = installer?.state()
            val running = installState is LinuxInstallCoordinator.State.Running
            val installed = installer?.hasInstalledBase() == true
            label.text = when {
                installer == null -> "Start OpenCode to prepare the Linux base."
                running && (installState as LinuxInstallCoordinator.State.Running).cancelling -> "Cancelling Linux preparation…"
                running -> "Downloading and preparing Linux… Keep OpenCode running."
                installed -> "Linux base prepared. " +
                    (if (status?.state == ServerState.RUNNING) controller.linuxStatus() else "Server is not running.") +
                    "\nRequested: Linux shell ${if (config.linuxEnabled) "on" else "off"}; direct Linux DNS ${if (config.linuxDirectDns) "on" else "off"}. Changes apply after server restart." +
                    (OcServerService.currentLinuxDnsWarning()?.let { "\n$it" } ?: "")
                installState is LinuxInstallCoordinator.State.Failed -> when (installState.reason) {
                    LinuxInstallCoordinator.FailureReason.PERMISSION -> "Linux preparation failed: a file operation was denied."
                    LinuxInstallCoordinator.FailureReason.IO -> "Linux preparation failed during a network or file operation."
                    LinuxInstallCoordinator.FailureReason.INVALID_DATA -> "Linux preparation failed an image or data validation check."
                    LinuxInstallCoordinator.FailureReason.UNEXPECTED -> "Linux preparation failed unexpectedly."
                }
                installState is LinuxInstallCoordinator.State.Cancelled -> "Preparation cancelled."
                else -> "Linux base is not prepared."
            }
            linuxInstallButton?.isEnabled = installer != null && status?.state == ServerState.RUNNING && !running && !installed
            linuxCancelButton?.isEnabled = running && !(installState as LinuxInstallCoordinator.State.Running).cancelling
            linuxShellButton?.text = if (config.linuxEnabled) "Turn Linux shell off" else "Enable Linux shell"
            linuxShellButton?.isEnabled = !running && (installed || config.linuxEnabled)
            linuxDnsButton?.text = if (config.linuxDirectDns) "Turn direct Linux DNS off" else "Allow direct Linux DNS"
            linuxDnsButton?.isEnabled = !running && (config.linuxEnabled || config.linuxDirectDns)
            linuxTestButton?.isEnabled = !running && (installed || config.linuxEnabled)
            linuxCleanupButton?.isEnabled = !running && installed
        }
    }

    // ---- tiny layout helpers ----------------------------------------------------------

    private fun labeledRow(label: String, view: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 16, 0, 16)
            addView(TextView(this@SettingsActivity).apply { text = label; textSize = 13f })
            addView(view)
        }

    private fun switchRow(
        label: String,
        checked: Boolean,
        description: String,
        onChange: (Boolean) -> Unit,
    ): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 24, 0, 8)
            val column = LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@SettingsActivity).apply { text = label; textSize = 15f })
                addView(TextView(this@SettingsActivity).apply { text = description; textSize = 12f })
            }
            addView(column)
            addView(
                Switch(this@SettingsActivity).apply {
                    isChecked = checked
                    setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
                },
            )
        }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
        }

    private fun buttonRow(text: String, onClick: () -> Unit): Button =
        button(text, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also { it.setMargins(0, 12, 0, 12) }
        }
}