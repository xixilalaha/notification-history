package com.example.notificationhistory

import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keyset paging avoids increasingly expensive OFFSET scans and supports reloading dropped pages. */
class HistoryPagingSource(private val db: HistoryDb, private val query: String, private val pkg: String?) : PagingSource<Long, HistoryRecord>() {
    override suspend fun load(params: LoadParams<Long>): LoadResult<Long, HistoryRecord> = withContext(Dispatchers.IO) {
        try {
            val direction = when (params) {
                is LoadParams.Prepend -> PageDirection.NEWER
                is LoadParams.Append -> PageDirection.OLDER
                is LoadParams.Refresh -> PageDirection.REFRESH
            }
            val page = db.window(query, pkg, params.key, direction, params.loadSize)
            LoadResult.Page(page.records,
                prevKey = if (page.hasNewer) page.records.firstOrNull()?.id else null,
                nextKey = if (page.hasOlder) page.records.lastOrNull()?.id else null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { LoadResult.Error(error) }
    }
    override fun getRefreshKey(state: PagingState<Long, HistoryRecord>): Long? =
        state.anchorPosition?.let { state.closestItemToPosition(it)?.id }
}
