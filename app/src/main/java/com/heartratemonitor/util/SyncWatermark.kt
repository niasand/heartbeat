package com.heartratemonitor.util

object SyncWatermark {
    /**
     * Advance the watermark to the newest successfully uploaded timestamp.
     * Never use wall-clock "now", which can skip records written during upload.
     */
    fun nextWatermark(previous: Long, uploadedTimestamps: Collection<Long>): Long {
        val maxUploaded = uploadedTimestamps.maxOrNull() ?: return previous
        return maxOf(previous, maxUploaded)
    }
}
