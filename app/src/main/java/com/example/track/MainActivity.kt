package com.example.track

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.core.content.ContextCompat
import com.example.track.data.Repo
import com.example.track.location.GpsHub
import com.example.track.map.OfflineMap
import com.example.track.network.TelemetryPoller
import com.example.track.network.Uploader
import com.example.track.service.TrackerService
import com.example.track.ui.AppRoot
import com.example.track.ui.MainViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OfflineMap.configure(this)   // до создания MapView
        Repo.init(this)
        Uploader.start(this)
        // единый источник GPS на весь процесс — не пересоздаётся при смене экранов/смены
        GpsHub.ensure(this)
        // опрос API мониторинга на весь процесс: температура салона/приборы
        // обновляются и без захода на экран «Приборы»
        TelemetryPoller.start()

        // новый запуск экрана (не поворот): если смена закончена — прошлый трек не показываем
        if (savedInstanceState == null && !Repo.isShiftActive()) Repo.clearFinishedShift()

        // смена была начата, а сервис убит (обновление, нехватка памяти) — поднимаем
        if (Repo.isShiftActive()) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, TrackerService::class.java).setAction(TrackerService.ACTION_RESUME)
                )
            } catch (_: Exception) {
            }
        }

        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                AppRoot(vm = viewModel)
            }
        }
    }
}
