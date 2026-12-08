package com.example.appfoco.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfoco.data.AppDatabase
import com.example.appfoco.data.AppRepository
import com.example.appfoco.data.entity.AppSettingsEntity
import com.example.appfoco.data.entity.DailyOfensivaLogEntity
import com.example.appfoco.data.entity.ForbiddenRuleEntity
import com.example.appfoco.data.entity.HabitEntity
import com.example.appfoco.data.entity.HabitLogEntity
import com.example.appfoco.data.entity.OfensivaEntity
import com.example.appfoco.data.entity.RuleLogEntity
import com.example.appfoco.data.entity.TaskEntity
import com.example.appfoco.data.formatToBrazilianDate
import com.example.appfoco.data.getDaysDifference
import com.example.appfoco.utils.BackupData
import com.example.appfoco.utils.BackupManager
import com.example.appfoco.widget.FocoAppWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class OfensivasViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = AppDatabase.getDatabase(application).appDao()
    private val repository = AppRepository(dao, application)

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _ofensivas = MutableStateFlow<List<OfensivaEntity>>(emptyList())
    val ofensivas: StateFlow<List<OfensivaEntity>> = _ofensivas

    val settings: StateFlow<AppSettingsEntity?> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _currentDate = MutableStateFlow(SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()))
    val currentDate: StateFlow<String> = _currentDate

    val maxHighestStreak: StateFlow<Int> = ofensivas
        .map { list -> list.maxOfOrNull { it.highestStreak } ?: 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val extinguishedCount: StateFlow<Int> = repository.settingsFlow
        .map { it?.totalLostOfensivasCount ?: 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val _editingOfensivaId = MutableStateFlow<Long?>(null)
    val editingOfensivaId: StateFlow<Long?> = _editingOfensivaId

    private val _habitsForEditing = MutableStateFlow<List<HabitEntity>>(emptyList())
    val habitsForEditing: StateFlow<List<HabitEntity>> = _habitsForEditing

    private val _tasksForEditing = MutableStateFlow<List<TaskEntity>>(emptyList())
    val tasksForEditing: StateFlow<List<TaskEntity>> = _tasksForEditing

    private val _rulesForEditing = MutableStateFlow<List<ForbiddenRuleEntity>>(emptyList())
    val rulesForEditing: StateFlow<List<ForbiddenRuleEntity>> = _rulesForEditing

    private val _habitLogs = MutableStateFlow<List<HabitLogEntity>>(emptyList())
    val habitLogs: StateFlow<List<HabitLogEntity>> = _habitLogs

    private val _ruleLogs = MutableStateFlow<List<RuleLogEntity>>(emptyList())
    val ruleLogs: StateFlow<List<RuleLogEntity>> = _ruleLogs

    private val _allHabitLogs = MutableStateFlow<List<HabitLogEntity>>(emptyList())
    val allHabitLogs: StateFlow<List<HabitLogEntity>> = _allHabitLogs

    private val _allTasks = MutableStateFlow<List<TaskEntity>>(emptyList())
    val allTasks: StateFlow<List<TaskEntity>> = _allTasks

    private val _allRuleLogs = MutableStateFlow<List<RuleLogEntity>>(emptyList())
    val allRuleLogs: StateFlow<List<RuleLogEntity>> = _allRuleLogs

    init {
        viewModelScope.launch {
            try {
                val settings = dao.getSettings()
                if (settings == null) {
                    dao.insertOrUpdateSettings(AppSettingsEntity(id = 1L))
                }

                performMidnightCheck()

                launch {
                    try {
                        refreshHistoryData()
                    } catch (_: Exception) {
                    }
                }

                launch {
                    while (isActive) {
                        val now = Calendar.getInstance()
                        val nextMidnight = Calendar.getInstance().apply {
                            add(Calendar.DAY_OF_MONTH, 1)
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        val millisUntilMidnight = maxOf(1000L, nextMidnight.timeInMillis - now.timeInMillis)
                        delay(millisUntilMidnight)
                        performMidnightCheck()
                    }
                }

                launch {
                    dao.getAllOfensivasFlow().collect { list ->
                        _ofensivas.value = list
                        _isLoading.value = false
                    }
                }
                launch {
                    currentDate.collect {
                        dao.getAllOfensivas().forEach { of ->
                            evaluateOfensivaProgress(of.id)
                        }
                    }
                }
                launch {
                    currentDate.flatMapLatest { date ->
                        dao.getHabitLogsForDateFlow(date)
                    }.collect { _habitLogs.value = it }
                }
                launch {
                    currentDate.flatMapLatest { date ->
                        dao.getRuleLogsForDateFlow(date)
                    }.collect { _ruleLogs.value = it }
                }
                launch {
                    _editingOfensivaId.flatMapLatest { id ->
                        if (id == null) flowOf(emptyList())
                        else dao.getHabitsForOfensivaFlow(id)
                    }.collect { _habitsForEditing.value = it }
                }
                launch {
                    _editingOfensivaId.flatMapLatest { id ->
                        val date = currentDate.value
                        if (id == null) flowOf(emptyList())
                        else dao.getTasksForOfensivaAndDateFlow(id, date)
                    }.collect { _tasksForEditing.value = it }
                }
                launch {
                    _editingOfensivaId.flatMapLatest { id ->
                        if (id == null) flowOf(emptyList())
                        else dao.getRulesForOfensivaFlow(id)
                    }.collect { _rulesForEditing.value = it }
                }
            } catch (_: Exception) {
                _isLoading.value = false
            }
        }
    }

    fun performMidnightCheck() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val realToday = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
                _currentDate.value = realToday

                val allOfensivas = dao.getAllOfensivas()
                for (of in allOfensivas) {
                    evaluateOfensivaProgress(of.id)
                }

                refreshHistoryData()
                FocoAppWidgetProvider.triggerUpdate(getApplication())
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun incrementLostCount() {
        try {
            val settings = dao.getSettings() ?: AppSettingsEntity()
            dao.insertOrUpdateSettings(settings.copy(totalLostOfensivasCount = settings.totalLostOfensivasCount + 1))
        } catch (_: Exception) {
        }
    }

    fun refreshHistoryData() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _allHabitLogs.value = dao.getAllHabitLogs()
                _allTasks.value = dao.getAllTasks().filter { !it.name.contains("estudar 30", ignoreCase = true) }
                _allRuleLogs.value = dao.getAllRuleLogs()
                _ofensivas.value = dao.getAllOfensivas()
            } catch (_: Exception) {
            }
        }
    }

    fun setEditingOfensivaId(id: Long?) {
        _editingOfensivaId.value = id
    }

    fun createOfensiva(name: String, initialItemName: String, type: String) {
        viewModelScope.launch {
            try {
                if (name.isBlank() || initialItemName.isBlank()) return@launch
                val date = repository.getCurrentDate()
                val ofensivaId = dao.insertOrUpdateOfensiva(
                    OfensivaEntity(
                        name = name,
                        lastActiveDate = date,
                        createdDate = date,
                        lastProgressDate = date,
                        streakCount = 1,
                        highestStreak = 1,
                        isAlive = true
                    )
                )
                dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 1, true))

                when (type) {
                    "Hábito" -> dao.insertHabit(HabitEntity(ofensivaId = ofensivaId, name = initialItemName, daysOfWeek = "1,2,3,4,5,6,7"))
                    "Tarefa" -> dao.insertTask(TaskEntity(ofensivaId = ofensivaId, name = initialItemName, date = date))
                    "Proibido" -> dao.insertRule(ForbiddenRuleEntity(ofensivaId = ofensivaId, name = initialItemName))
                }
                evaluateOfensivaProgress(ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun updateOfensivaName(ofensiva: OfensivaEntity, newName: String) {
        viewModelScope.launch {
            try {
                dao.insertOrUpdateOfensiva(ofensiva.copy(name = newName))
                FocoAppWidgetProvider.triggerUpdate(getApplication())
            } catch (_: Exception) {
            }
        }
    }

    fun deleteOfensiva(ofensiva: OfensivaEntity) {
        viewModelScope.launch {
            try {
                dao.deleteOfensiva(ofensiva)
                FocoAppWidgetProvider.triggerUpdate(getApplication())
            } catch (_: Exception) {
            }
        }
    }

    fun addHabit(ofensivaId: Long, name: String, description: String?, daysOfWeek: String) {
        viewModelScope.launch {
            try {
                dao.insertHabit(HabitEntity(ofensivaId = ofensivaId, name = name, description = description, daysOfWeek = daysOfWeek))
                evaluateOfensivaProgress(ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun updateHabit(habit: HabitEntity) {
        viewModelScope.launch {
            try {
                dao.insertHabit(habit)
                evaluateOfensivaProgress(habit.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun deleteHabit(habit: HabitEntity) {
        viewModelScope.launch {
            try {
                dao.deleteHabit(habit)
                evaluateOfensivaProgress(habit.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun toggleHabitLog(habit: HabitEntity, isCompleted: Boolean) {
        viewModelScope.launch {
            try {
                val date = currentDate.value
                dao.insertOrUpdateHabitLog(HabitLogEntity(habitId = habit.id, date = date, isCompleted = isCompleted))
                evaluateOfensivaProgress(habit.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun addTask(ofensivaId: Long, name: String, description: String?) {
        viewModelScope.launch {
            try {
                val date = currentDate.value
                dao.insertTask(TaskEntity(ofensivaId = ofensivaId, name = name, description = description, date = date))
                evaluateOfensivaProgress(ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun updateTask(task: TaskEntity) {
        viewModelScope.launch {
            try {
                dao.updateTask(task)
                evaluateOfensivaProgress(task.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun toggleTask(task: TaskEntity, isCompleted: Boolean) {
        viewModelScope.launch {
            try {
                dao.updateTask(task.copy(isCompleted = isCompleted))
                evaluateOfensivaProgress(task.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun deleteTask(task: TaskEntity) {
        viewModelScope.launch {
            try {
                dao.deleteTask(task)
                evaluateOfensivaProgress(task.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun addRule(ofensivaId: Long, name: String, description: String?) {
        viewModelScope.launch {
            try {
                dao.insertRule(ForbiddenRuleEntity(ofensivaId = ofensivaId, name = name, description = description))
                evaluateOfensivaProgress(ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun updateRule(rule: ForbiddenRuleEntity) {
        viewModelScope.launch {
            try {
                dao.updateRule(rule)
                evaluateOfensivaProgress(rule.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun deleteRule(rule: ForbiddenRuleEntity) {
        viewModelScope.launch {
            try {
                dao.deleteRule(rule)
                evaluateOfensivaProgress(rule.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun toggleRuleLog(rule: ForbiddenRuleEntity, isBroken: Boolean) {
        viewModelScope.launch {
            try {
                val date = currentDate.value
                dao.insertOrUpdateRuleLog(RuleLogEntity(ruleId = rule.id, date = date, isBroken = isBroken))
                evaluateOfensivaProgress(rule.ofensivaId)
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun evaluateOfensivaProgress(ofensivaId: Long) {
        viewModelScope.launch {
            try {
                val ofensiva = dao.getOfensivaById(ofensivaId) ?: return@launch
                val date = currentDate.value

                // 1. Check if date is BEFORE creation date
                val createdDate = if (ofensiva.createdDate.isNotBlank()) formatToBrazilianDate(ofensiva.createdDate) else date
                val daysFromCreation = getDaysDifference(createdDate, date)

                if (daysFromCreation < 0) {
                    val uncreated = ofensiva.copy(
                        streakCount = 0,
                        isAlive = false,
                        lastProgressDate = null,
                        lastActiveDate = date
                    )
                    dao.insertOrUpdateOfensiva(uncreated)
                    dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 0, false))
                    FocoAppWidgetProvider.triggerUpdate(getApplication())
                    refreshHistoryData()
                    return@launch
                }

                val allHabits = dao.getHabitsForOfensiva(ofensivaId)
                val tasksForToday = dao.getTasksForOfensivaAndDate(ofensivaId, date)
                val rules = dao.getRulesForOfensiva(ofensivaId)
                val isProhibitedOnly = allHabits.isEmpty() && tasksForToday.isEmpty() && rules.isNotEmpty()

                // 2. Pure Mathematical Calculation based on days difference from createdDate
                if (isProhibitedOnly) {
                    val ruleLogs = dao.getRuleLogsForDate(date)
                    val anyRuleBroken = rules.any { r -> ruleLogs.any { it.ruleId == r.id && it.isBroken } }

                    if (anyRuleBroken) {
                        val updated = ofensiva.copy(
                            streakCount = 0,
                            isAlive = false,
                            lastProgressDate = null,
                            lastActiveDate = date
                        )
                        dao.insertOrUpdateOfensiva(updated)
                        dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 0, false))
                    } else {
                        val calculatedStreak = 1 + maxOf(0, daysFromCreation)
                        val updated = ofensiva.copy(
                            streakCount = calculatedStreak,
                            highestStreak = maxOf(ofensiva.highestStreak, calculatedStreak),
                            lastProgressDate = date,
                            lastActiveDate = date,
                            isAlive = true
                        )
                        dao.insertOrUpdateOfensiva(updated)
                        dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, calculatedStreak, true))
                    }
                } else {
                    // Habit / Task Ofensiva
                    val lastActive = formatToBrazilianDate(ofensiva.lastActiveDate)
                    val diffDays = getDaysDifference(lastActive, date)

                    val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                    val currentDateObj = try {
                        sdf.parse(date)
                    } catch (_: Exception) {
                        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).parse(date)
                    } ?: Date()

                    val cal = Calendar.getInstance().apply { time = currentDateObj }
                    val todayDayOfWeek = cal.get(Calendar.DAY_OF_WEEK).toString()

                    val habitsForToday = allHabits.filter { habit ->
                        val daysList = habit.daysOfWeek.split(",")
                        daysList.contains(todayDayOfWeek)
                    }

                    val logs = dao.getHabitLogsForDate(date)
                    val ruleLogs = dao.getRuleLogsForDate(date)
                    val anyRuleBroken = rules.any { r -> ruleLogs.any { it.ruleId == r.id && it.isBroken } }

                    if (anyRuleBroken) {
                        val updated = ofensiva.copy(
                            streakCount = 0,
                            isAlive = false,
                            lastProgressDate = null,
                            lastActiveDate = date
                        )
                        dao.insertOrUpdateOfensiva(updated)
                        dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 0, false))
                    } else {
                        val hasItemsToday = habitsForToday.isNotEmpty() || tasksForToday.isNotEmpty() || rules.isNotEmpty()
                        val allHabitsDone = habitsForToday.isEmpty() || habitsForToday.all { h -> logs.any { it.habitId == h.id && it.isCompleted } }
                        val allTasksDone = tasksForToday.isEmpty() || tasksForToday.all { it.isCompleted }
                        val allDone = hasItemsToday && allHabitsDone && allTasksDone

                        val isNewDay = lastActive != date
                        val completedYesterday = (diffDays == 1) && (ofensiva.lastProgressDate == lastActive)

                        if (isNewDay && diffDays > 1) {
                            // Jumped > 1 day -> Intermediate days skipped! ZERO OUT!
                            if (ofensiva.streakCount > 0) {
                                incrementLostCount()
                            }
                            val zeroed = ofensiva.copy(
                                streakCount = 0,
                                isAlive = false,
                                lastProgressDate = null,
                                lastActiveDate = date
                            )
                            dao.insertOrUpdateOfensiva(zeroed)
                            dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 0, false))
                        } else if (isNewDay && diffDays == 1 && !completedYesterday) {
                            // Yesterday was uncompleted -> ZERO OUT!
                            if (ofensiva.streakCount > 0) {
                                incrementLostCount()
                            }
                            val zeroed = ofensiva.copy(
                                streakCount = 0,
                                isAlive = false,
                                lastProgressDate = null,
                                lastActiveDate = date
                            )
                            dao.insertOrUpdateOfensiva(zeroed)
                            dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 0, false))
                        } else {
                            if (allDone) {
                                val newStreak = if (ofensiva.streakCount == 0) {
                                    1
                                } else if (ofensiva.lastProgressDate != date) {
                                    ofensiva.streakCount + 1
                                } else {
                                    ofensiva.streakCount
                                }
                                val updated = ofensiva.copy(
                                    streakCount = newStreak,
                                    lastProgressDate = date,
                                    lastActiveDate = date,
                                    highestStreak = maxOf(ofensiva.highestStreak, newStreak),
                                    isAlive = true
                                )
                                dao.insertOrUpdateOfensiva(updated)
                                dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, newStreak, true))
                            } else {
                                val baseStreak = if (isNewDay && completedYesterday) ofensiva.streakCount else if (ofensiva.lastProgressDate == date) maxOf(0, ofensiva.streakCount - 1) else ofensiva.streakCount
                                val updated = ofensiva.copy(
                                    streakCount = baseStreak,
                                    isAlive = false,
                                    lastActiveDate = date,
                                    lastProgressDate = if (ofensiva.lastProgressDate == date) null else ofensiva.lastProgressDate
                                )
                                dao.insertOrUpdateOfensiva(updated)
                                dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, baseStreak, false))
                            }
                        }
                    }
                }
                FocoAppWidgetProvider.triggerUpdate(getApplication())
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun reigniteOfensiva(ofensivaId: Long) {
        viewModelScope.launch {
            try {
                val ofensiva = dao.getOfensivaById(ofensivaId) ?: return@launch
                val date = repository.getCurrentDate()
                dao.insertOrUpdateOfensiva(
                    ofensiva.copy(
                        streakCount = 1,
                        isAlive = true,
                        lastActiveDate = date,
                        lastProgressDate = date
                    )
                )
                dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 1, true))
                FocoAppWidgetProvider.triggerUpdate(getApplication())
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun zeroOfensiva(ofensivaId: Long) {
        viewModelScope.launch {
            try {
                val ofensiva = dao.getOfensivaById(ofensivaId) ?: return@launch
                val date = currentDate.value
                dao.insertOrUpdateOfensiva(
                    ofensiva.copy(
                        streakCount = 0,
                        isAlive = false,
                        lastProgressDate = null
                    )
                )
                dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(ofensivaId, date, 0, false))
                FocoAppWidgetProvider.triggerUpdate(getApplication())
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }

    fun resetAllData() {
        viewModelScope.launch {
            try {
                repository.resetAllData()
                dao.clearRuleLogs()
                dao.clearOfensivaLogs()
                refreshHistoryData()
            } catch (_: Exception) {
            }
        }
    }
}
