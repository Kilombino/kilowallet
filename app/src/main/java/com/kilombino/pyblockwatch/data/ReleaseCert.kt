package com.kilombino.pyblockwatch.data

/**
 * Kilowallet's release signing certificate, pinned. An in-app update must be signed with exactly this one (and with
 * the installed app's, which Android checks too), whatever the installed copy was signed with: a debug or
 * re-signed install can't accept an APK signed like itself, and a release whose notes and APK were both replaced
 * still can't be installed from here.
 */
object ReleaseCert {
    const val SHA256 = "b8d7ad679fbfbe39f5640bce01d675347f52b27b7ae6f3731d2ad982c92ef135"

    /** [signers]: the SHA-256 of each certificate the APK is signed with (lowercase hex). */
    fun signedByRelease(signers: Set<String>): Boolean = signers.map { it.lowercase() }.toSet() == setOf(SHA256)
}
