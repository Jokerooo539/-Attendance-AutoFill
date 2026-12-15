package com.jokerooo539.attendanceautofill

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var imported by mutableStateOf<List<AttendanceRow>>(emptyList())
    private var importMessage by mutableStateOf("Choose an .xlsx workbook to begin.")
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { XlsxAttendanceReader(contentResolver).read(uri, "Nov") }
                    .onSuccess { rows ->
                        imported = rows
                        importMessage = "Loaded ${rows.size} employee/date entries from Nov."
                    }
                    .onFailure { importMessage = "Could not read workbook: ${it.message}" }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Scaffold { padding ->
                    Column(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Attendance AutoFill", style = MaterialTheme.typography.headlineMedium)
                        Text("Daily Attendance • com.hsrapps.laborbook", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { picker.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) }) {
                            Text("Import Excel workbook")
                        }
                        Text(importMessage)
                        Text("Preview only — no attendance is changed in the target app yet.", color = MaterialTheme.colorScheme.error)
                        Text("Attendance mapping", style = MaterialTheme.typography.titleMedium)
                        Text("P → P (1.0×)   P1 → 1½P (1.5×)   PP → 2P (2.0×)   A → Absent   HALF → ½ (0.5×)")
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(imported.take(250)) { row ->
                                ElevatedCard {
                                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                        Text("${row.employee} • ${row.block}", style = MaterialTheme.typography.titleSmall)
                                        Text("${row.date}  |  ${row.status}  |  Advance: ₹${row.advance}")
                                        if (row.warning != null) Text(row.warning, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
