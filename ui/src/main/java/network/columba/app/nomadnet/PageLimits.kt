// SPDX-License-Identifier: MPL-2.0
package network.columba.app.nomadnet

/** How long to wait for a NomadNet page, and the largest one to accept. */
data class PageLimits(
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    /** 0 means no limit. */
    val maxBytes: Int = 0,
) {
    val maxBytesOrNone: Long get() = if (maxBytes > 0) maxBytes.toLong() else Long.MAX_VALUE

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 60
        const val MIN_TIMEOUT_SECONDS = 10
        const val MAX_TIMEOUT_SECONDS = 3_600
    }
}
