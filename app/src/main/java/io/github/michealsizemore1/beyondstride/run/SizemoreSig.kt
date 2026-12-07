package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * 🔏 Is this really one of the owner's Sizemore apps? (Dec 7 2026 audit fix.)
 * Every companion app (M&C Money, Health Records, Chronicle, the games…) is signed with the one shared Sizemore key
 * (android-signing/key.enc, alias "mcmoney", in the Command Center repo). [CERT] is that key's certificate SHA-256,
 * read from the signed release APKs (money-app-44, trivia-app-6, chronicle-app-6, xc-app-7, retirement-app-21 all match).
 * BeyondStride itself is signed with a different key (top25.keystore), which is the `BS_CERT` the companion apps check.
 */
object SizemoreSig {
    /** SHA-256 of the shared Sizemore signing certificate (lower-case hex, no colons). */
    const val CERT = "6c184e3b8f0556d140aaf4a815c0296edaa76009b5fb9093dd22debe5bccaa87"

    /** SHA-256 of each certificate the package is (or was, with key rotation) signed with. Empty if not installed. */
    fun certs(ctx: Context, pkg: String): Set<String> = try {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val sigs = if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
            if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } ?: emptyArray()
            else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        sigs.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    } catch (e: Exception) { emptySet() }

    /** The package is installed and signed with the Sizemore key. */
    fun signed(ctx: Context, pkg: String): Boolean = CERT in certs(ctx, pkg)

    /** [pkg] is signed with the Sizemore key and, when [authority] is given, that provider really belongs to [pkg]. */
    fun trusted(ctx: Context, pkg: String, authority: String? = null): Boolean {
        if (!signed(ctx, pkg)) return false
        if (authority == null) return true
        return try { ctx.packageManager.resolveContentProvider(authority, 0)?.packageName == pkg } catch (e: Exception) { false }
    }
}
