package com.example.mark2.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.*
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.Planner
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.tactilePressScale
import com.example.mark2.worker.SousChefEngine
import kotlinx.coroutines.launch
import java.util.*

@Composable
fun WeekAndLivingDocsDetailedPane(
    repository: VaultRepository,
    activeTasks: List<TaskItem>,
    chores: List<ChoreItem>,
    habits: List<HabitItem>,
    groceries: List<MarkdownListItem>,
    workSchedule: Map<String, String>,
    onStepBackToToday: () -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()
    val planner = remember { Planner(repository) }
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()

    val phaseState = remember(workSchedule, scheduleOverrides) {
        SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = Calendar.getInstance(),
            scheduleOverrides = scheduleOverrides
        )
    }
    val todayShortStr = phaseState.logicalDayShort

    val sousChefEngine = remember { SousChefEngine(MarkConfig.VAULT_ROOT) }
    var showKitchenModal by remember { mutableStateOf(false) }
    var kitchenRefreshTick by remember { mutableIntStateOf(0) }

    val activeWeekAnchor = remember(workSchedule, kitchenRefreshTick) {
        sousChefEngine.resolveCurrentOrUpcomingWeekAnchor(workSchedule)
    }
    val activeMeals = remember(activeWeekAnchor, kitchenRefreshTick) {
        sousChefEngine.getActiveWeekMeals(activeWeekAnchor)
    }
    val rollingGroceries = remember(kitchenRefreshTick, groceries) {
        sousChefEngine.parseGroceryList()
    }
    val needsPreWeekendReview = remember(workSchedule, kitchenRefreshTick) {
        sousChefEngine.shouldTriggerPreWeekendReview(workSchedule)
    }
    val unconfirmedStoresCount = remember(rollingGroceries) {
        rollingGroceries.count {
            it.store == "Unassigned" || it.needsVarietalConfirm || it.store.startsWith("Confirm?")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "WEEK & LIVING DOCS",
                color = colors.accentViolet,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.1.sp
            )
            Text(
                text = "Step back to Today ↙",
                color = colors.accentCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .tactilePressScale()
                    .clickable { onStepBackToToday() }
            )
        }

        HobonichiSevenColumnWeekCard(
            repository = repository,
            workSchedule = workSchedule,
            scheduleOverrides = scheduleOverrides,
            activeTasks = activeTasks,
            todayShort = todayShortStr,
            onTaskDayChange = { task, newDay ->
                val newTask = task.copy(assignedDay = newDay)
                scope.launch { planner.onTaskScheduleMutated(task, newTask) }
                repository.updateTaskDay(task, newDay)
            },
        )

        HabitTrackerGlassCard(
            habits = habits,
            onToggleDay = { habitName, dayCode ->
                repository.toggleHabitDay(habitName, dayCode)
            }
        )

        WeekendActionRosterCard(
            tasks = activeTasks,
            chores = chores,
            workSchedule = workSchedule,
            onTaskChangeDay = { task, newDay ->
                repository.updateTaskDay(task, newDay)
            },
            onChoreChangeDay = { chore, newDay ->
                repository.updateChoreDay(chore, newDay)
            }
        )

        // Kitchen, Meal Plan & Rolling Grocery Trigger Card
        Surface(
            color = colors.glassCard,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                1.dp,
                if (needsPreWeekendReview || unconfirmedStoresCount > 0) colors.accentAmber else colors.borderSubtle
            ),
            modifier = Modifier
                .fillMaxWidth()
                .tactilePressScale()
                .clickable { showKitchenModal = true }
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "🍳 Kitchen, Meal Plan & Rolling Groceries",
                        color = colors.inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Open ↗",
                        color = colors.accentViolet,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                val remainingDinners = activeMeals.count { it.slot == com.example.mark2.worker.MealSlot.DINNER && !it.isCooked }
                val remainingBfasts = activeMeals.count { it.slot == com.example.mark2.worker.MealSlot.BREAKFAST && !it.isCooked }
                Text(
                    text = "$remainingDinners dinners & $remainingBfasts breakfasts remaining • ${rollingGroceries.size} grocery items",
                    color = colors.inkSecondary,
                    fontSize = 12.sp
                )

                if (unconfirmedStoresCount > 0) {
                    Text(
                        text = "⚠️ $unconfirmedStoresCount item(s) need store or varietal confirmation",
                        color = colors.accentAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (needsPreWeekendReview) {
                    Text(
                        text = "📅 Off-days start tomorrow — tap to lock next week's meal plan",
                        color = colors.accentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showKitchenModal) {
        KitchenAndMealsModal(
            engine = sousChefEngine,
            activeWeekDate = activeWeekAnchor,
            onDismiss = { showKitchenModal = false },
            onOpenRawMarkdown = { showKitchenModal = false },
            onStateMutated = {
                kitchenRefreshTick++
                repository.recordFileMutation("03_Life_Admin/grocery_list.md")
            }
        )
    }
}
