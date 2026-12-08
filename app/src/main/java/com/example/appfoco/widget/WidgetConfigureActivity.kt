package com.example.appfoco.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.appfoco.data.AppDatabase
import com.example.appfoco.data.entity.OfensivaEntity
import com.example.appfoco.ui.theme.AppFocoTheme
import com.example.appfoco.ui.theme.DarkCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WidgetConfigureActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            appWidgetId = intent?.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            ) ?: intent?.extras?.getInt(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

            setContent {
                AppFocoTheme {
                    BackHandler {
                        try {
                            val cancelResult = Intent().apply {
                                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                            }
                            setResult(RESULT_CANCELED, cancelResult)
                        } catch (_: Exception) {
                        }
                        finish()
                    }

                    val ofensivasState = produceState<List<OfensivaEntity>>(initialValue = emptyList()) {
                        value = withContext(Dispatchers.IO) {
                            try {
                                val dao = AppDatabase.getDatabase(applicationContext).appDao()
                                dao.getAllOfensivas()
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }

                    val ofensivas = ofensivasState.value

                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(
                                text = "Escolha a Ofensiva para este Widget",
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            )
                            Text(
                                text = "Selecione qual ofensiva este widget irá monitorar na tela inicial:",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (ofensivas.isEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Nenhuma ofensiva cadastrada. Crie uma ofensiva no aplicativo primeiro.",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 14.sp
                                    )
                                    Button(onClick = { finish() }) {
                                        Text("Fechar")
                                    }
                                }
                            } else {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(ofensivas) { ofensiva ->
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    try {
                                                        saveWidgetSelection(this@WidgetConfigureActivity, appWidgetId, ofensiva.id)

                                                        val okResult = Intent().apply {
                                                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                                                        }
                                                        setResult(RESULT_OK, okResult)

                                                        val appWidgetManager = AppWidgetManager.getInstance(this@WidgetConfigureActivity)
                                                        CoroutineScope(Dispatchers.Main).launch {
                                                            withContext(Dispatchers.IO) {
                                                                FocoAppWidgetProvider.updateWidgetForId(this@WidgetConfigureActivity, appWidgetManager, appWidgetId)
                                                            }
                                                            finish()
                                                        }
                                                    } catch (_: Exception) {
                                                        finish()
                                                    }
                                                },
                                            colors = CardDefaults.cardColors(containerColor = DarkCard)
                                        ) {
                                            Column(modifier = Modifier.padding(16.dp)) {
                                                Text(ofensiva.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                val dayLabel = if (ofensiva.streakCount <= 1) "dia" else "dias"
                                                Text("Ofensiva: ${ofensiva.streakCount} $dayLabel", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            finish()
        }
    }

    companion object {
        private const val PREFS_NAME = "com.example.appfoco.widget.WidgetPrefs"
        private const val PREF_PREFIX_KEY = "widget_ofensiva_id_"

        fun saveWidgetSelection(context: Context, appWidgetId: Int, ofensivaId: Long) {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                prefs.putLong(PREF_PREFIX_KEY + appWidgetId, ofensivaId)
                if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                    prefs.putLong(PREF_PREFIX_KEY + "default", ofensivaId)
                }
                prefs.commit()
            } catch (_: Exception) {
            }
        }

        fun getWidgetSelection(context: Context, appWidgetId: Int): Long {
            return try {
                val prefs = context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                val id = prefs.getLong(PREF_PREFIX_KEY + appWidgetId, -1L)
                if (id != -1L) return id
                prefs.getLong(PREF_PREFIX_KEY + "default", -1L)
            } catch (_: Exception) {
                -1L
            }
        }

        fun deleteWidgetSelection(context: Context, appWidgetId: Int) {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                prefs.remove(PREF_PREFIX_KEY + appWidgetId)
                prefs.commit()
            } catch (_: Exception) {
            }
        }
    }
}
