package com.example.service

import com.example.data.Candle
import com.example.data.FetchDiag
import com.example.data.SweepSnapshot
import com.example.data.TelegramSubscriber
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process reactive state bus updated by EngineService and observed by MainViewModel.
 * Eliminates file-polling races on the UI thread.
 */
object ScannerRuntime {
    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _snapshot = MutableStateFlow(SweepSnapshot())
    val snapshot: StateFlow<SweepSnapshot> = _snapshot.asStateFlow()

    private val _fetchDiag = MutableStateFlow(FetchDiag())
    val fetchDiag: StateFlow<FetchDiag> = _fetchDiag.asStateFlow()

    private val _candles1m = MutableStateFlow<List<Candle>>(emptyList())
    val candles1m: StateFlow<List<Candle>> = _candles1m.asStateFlow()

    private val _subscribers = MutableStateFlow<List<TelegramSubscriber>>(emptyList())
    val subscribers: StateFlow<List<TelegramSubscriber>> = _subscribers.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun updateSnapshot(s: SweepSnapshot) {
        _snapshot.value = s
    }

    fun updateFetchDiag(d: FetchDiag) {
        _fetchDiag.value = d
    }

    fun updateCandles1m(list: List<Candle>) {
        _candles1m.value = list
    }

    fun updateSubscribers(list: List<TelegramSubscriber>) {
        _subscribers.value = list
    }
}
