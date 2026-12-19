package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.SeriesId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** In-memory [ReadingOrderRepository]: [choose] changes [readingOrders] as Room would, unless [chooseResult] fails. */
internal class FakeReadingOrderRepository(
    val readingOrders: MutableStateFlow<ReadingOrders> = MutableStateFlow(ReadingOrders()),
    var chooseResult: AppResult<Unit> = AppResult.Success(Unit),
) : ReadingOrderRepository {
    /** Runs inside every [choose], before it takes effect. */
    var beforeChoosing: suspend () -> Unit = {}

    /** One entry per [choose] call, in order. */
    val chosen = mutableListOf<Pair<SeriesId, ReadingOrderChoice?>>()

    override fun observeReadingOrders(): Flow<ReadingOrders> = readingOrders

    override suspend fun choose(
        seriesId: SeriesId,
        choice: ReadingOrderChoice?,
    ): AppResult<Unit> {
        chosen += seriesId to choice
        beforeChoosing()
        if (chooseResult is AppResult.Success) {
            readingOrders.update { current ->
                current.copy(
                    choices =
                        if (choice ==
                            null
                        ) {
                            current.choices - seriesId
                        } else {
                            current.choices + (seriesId to choice)
                        },
                )
            }
        }
        return chooseResult
    }
}
