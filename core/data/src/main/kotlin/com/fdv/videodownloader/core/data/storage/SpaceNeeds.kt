package com.fdv.videodownloader.core.data.storage

/** Free space a download needs in the private temp dir and in shared storage. */
data class SpaceNeed(val temp: Long, val shared: Long) {
    /** On one volume both parts compete for the same space. */
    fun fitsIn(tempFree: Long, sharedFree: Long, sameVolume: Boolean): Boolean =
        if (sameVolume) temp + shared <= tempFree else temp <= tempFree && shared <= sharedFree
}

/** A file is complete in the temp dir before it is copied to shared storage, so both copies exist for a while. */
object SpaceNeeds {
    fun single(size: Long) = SpaceNeed(temp = size, shared = size)

    /** Files run [parallel] at a time, so the temp dir holds at most the largest ones. */
    fun list(sizes: List<Long>, parallel: Int) =
        SpaceNeed(temp = sizes.sortedDescending().take(parallel).sum(), shared = sizes.sum())
}
