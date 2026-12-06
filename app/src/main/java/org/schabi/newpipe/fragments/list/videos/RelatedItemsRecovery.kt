package org.schabi.newpipe.fragments.list.videos

import io.reactivex.rxjava3.core.Single
import java.util.function.Supplier

/** Reuse in-memory related items, or recover them if fragment state could not be restored. */
internal object RelatedItemsRecovery {
    @JvmStatic
    fun load(
        cached: RelatedItemsInfo?,
        fetch: Supplier<Single<RelatedItemsInfo>>
    ): Single<RelatedItemsInfo> = Single.defer {
        if (cached != null) Single.just(cached) else fetch.get()
    }
}
