package com.example.track.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import com.example.track.Config
import com.example.track.data.TrackerState

/**
 * Корень приложения: два экрана с переключением внизу.
 *  - «Карта» — маршрут, метки, смена (MainScreen);
 *  - «Приборы» — спидометр и данные двигателя (DashboardScreen).
 * Смена и запись идут в сервисе, поэтому переключение экранов ничего не прерывает.
 */
@Composable
fun AppRoot(vm: MainViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val boardNeeded by TrackerState.boardNeeded.collectAsState()
    val boardNumber by TrackerState.boardNumber.collectAsState()

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Text("\uD83D\uDDFA", fontSize = 20.sp) },
                    label = { Text("Карта") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Text("\u23F1", fontSize = 20.sp) },
                    label = { Text("Приборы") }
                )
            }
        }
    ) { padding ->
        when (tab) {
            0 -> MainScreen(vm, padding)
            else -> DashboardScreen(padding)
        }
    }

    // диалог входа по борту: показываем всегда, сохранённое значение подставляем
    if (boardNeeded) {
        BoardEntryDialog(vm, boardNumber)
    }
}

/** Окно ввода номера борта: строго 4 цифры, клавиатура-цифры, ошибка вне допустимого. */
@Composable
private fun BoardEntryDialog(vm: MainViewModel, savedBoard: Int) {
    var text by rememberSaveable { mutableStateOf(if (savedBoard > 0) savedBoard.toString() else "") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = {},   // без борта дальше не пускаем
        title = { Text("Введите номер борта") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { v ->
                    // только цифры, не длиннее 4
                    val filtered = v.filter { it.isDigit() }.take(4)
                    text = filtered
                    error = null
                },
                label = { Text("Борт (4 цифры)") },
                isError = error != null,
                supportingText = { error?.let { Text(it) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number
                )
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val ok = vm.confirmBoard(text)
                    if (!ok) error = "Нужен борт из ${Config.BOARD_NUMBERS.first}–${Config.BOARD_NUMBERS.last}"
                }
            ) { Text("Войти") }
        },
        dismissButton = {}
    )
}
