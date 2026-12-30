package com.fr33music.core.designsystem.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.fr33music.core.domain.model.ScrollPosition
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun rememberPersistedLazyListState(
    viewKey: String,
    itemCount: Int,
    getSavedPosition: (String) -> ScrollPosition,
    onSavePosition: (String, ScrollPosition) -> Unit
): LazyListState {
    val initial = remember(viewKey) { getSavedPosition(viewKey) }
    val listState = remember(viewKey) {
        LazyListState(
            firstVisibleItemIndex = initial.index,
            firstVisibleItemScrollOffset = initial.offset
        )
    }

    var restoredForKey by remember(viewKey) {
        mutableStateOf(initial.index == 0 && initial.offset == 0)
    }

    LaunchedEffect(viewKey, itemCount) {
        if (!restoredForKey && itemCount > 0) {
            val clamped = initial.clamp(itemCount)
            if (listState.firstVisibleItemIndex != clamped.index ||
                listState.firstVisibleItemScrollOffset != clamped.offset
            ) {
                listState.scrollToItem(clamped.index, clamped.offset)
            }
            restoredForKey = true
        }
    }

    LaunchedEffect(viewKey, listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (listState.layoutInfo.totalItemsCount > 0) {
                    onSavePosition(viewKey, ScrollPosition(idx, off))
                }
            }
    }

    DisposableEffect(viewKey, listState) {
        onDispose {
            if (listState.layoutInfo.totalItemsCount > 0) {
                onSavePosition(
                    viewKey,
                    ScrollPosition(
                        index = listState.firstVisibleItemIndex,
                        offset = listState.firstVisibleItemScrollOffset
                    )
                )
            }
        }
    }

    return listState
}
