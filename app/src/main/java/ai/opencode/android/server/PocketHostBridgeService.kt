package ai.opencode.android.server

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.io.File
import java.security.MessageDigest

/**
 * First stage of a PocketHost integration. Deliberately only reports readiness;
 * it cannot execute commands, enumerate files, expose credentials, or change state.
 * Every transaction checks both the Android calling UID and the pinned release certificate.
 */
class PocketHostBridgeService : Service() {
    private val endpoint = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            if (code != STATUS_TRANSACTION) return super.onTransact(code, data, reply, flags)
            if (!isTrustedCaller(Binder.getCallingUid())) throw SecurityException("Caller not authorized")
            data.enforceInterface(DESCRIPTOR)
            val response = reply ?: return false
            val linuxEnabled = ServerConfig.get(this@PocketHostBridgeService).linuxEnabled
            val rootPrepared = File(filesDir, "linux-userland/rootfs/.opencode-rootfs").isFile
            val controller = OcServerService.controller(this@PocketHostBridgeService)
            val status = controller?.linuxStatus() ?: "OpenCode server is not running"
            response.writeNoException()
            response.writeInt(PROTOCOL_VERSION)
            response.writeInt(if (rootPrepared) 1 else 0)
            response.writeInt(if (linuxEnabled) 1 else 0)
            response.writeString(status.take(240))
            return true
        }
    }

    private fun isTrustedCaller(uid: Int): Boolean {
        val packages = packageManager.getPackagesForUid(uid) ?: return false
        if (packages.size != 1 || packages[0] != TRUSTED_PACKAGE) return false
        val info = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(TRUSTED_PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) { return false }
        val signing = info.signingInfo ?: return false
        // Reject multiple signers and rotations until an explicit rotation policy is reviewed.
        if (signing.hasMultipleSigners()) return false
        val certificates = signing.apkContentsSigners ?: return false
        if (certificates.size != 1) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(certificates[0].toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return MessageDigest.isEqual(hex.toByteArray(Charsets.US_ASCII), TRUSTED_SHA256.toByteArray(Charsets.US_ASCII))
    }

    override fun onBind(intent: Intent?): IBinder = endpoint

    companion object {
        private const val TRUSTED_PACKAGE = "app.pockethost.mobile"
        private const val TRUSTED_SHA256 = "1d984606f7499837bab9b1bc458de49b9369dc02f51590624bed1a1c9527a74f"
        private const val DESCRIPTOR = "ai.opencode.android.pockethost.v1"
        private const val STATUS_TRANSACTION = IBinder.FIRST_CALL_TRANSACTION
        private const val PROTOCOL_VERSION = 1
    }
}
