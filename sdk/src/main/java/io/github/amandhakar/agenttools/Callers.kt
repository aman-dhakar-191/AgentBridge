package io.github.amandhakar.agenttools

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import java.security.MessageDigest

/** The app on the other end of a binder call, pinned to its signing key so a look-alike can't reuse an approval. */
data class Caller(
    val packageName: String,
    val label: String,
    val certSha256: String,
    val isSelf: Boolean,
) {
    val key: String get() = "$packageName|$certSha256"
}

internal object Callers {
    fun identify(ctx: Context, uid: Int): Caller? {
        val pm = ctx.packageManager
        if (uid == Process.myUid()) return Caller(ctx.packageName, label(pm, ctx.packageName), "", true)
        // A shared user id could be any of several apps, so it is refused.
        val pkg = pm.getPackagesForUid(uid)?.singleOrNull() ?: return null
        val cert = certSha256(pm, pkg) ?: return null
        return Caller(pkg, label(pm, pkg), cert, false)
    }

    private fun label(pm: PackageManager, pkg: String): String = try {
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    } catch (_: Exception) {
        pkg
    }

    fun certSha256(pm: PackageManager, pkg: String): String? {
        try {
            if (android.os.Build.VERSION.SDK_INT < 28) {
                @Suppress("DEPRECATION")
                val sigs = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: return null
                return sigs.map { sha256(it.toByteArray()) }.sorted().joinToString(",").ifEmpty { null }
            }
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
            val signers = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            val certs = if (info.hasMultipleSigners()) signers.toList() else listOfNotNull(signers.lastOrNull())
            return certs.map { sha256(it.toByteArray()) }.sorted().joinToString(",").ifEmpty { null }
        } catch (_: Exception) {
            return null
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
