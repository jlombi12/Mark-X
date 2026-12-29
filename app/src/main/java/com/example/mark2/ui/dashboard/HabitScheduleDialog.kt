package com.example.mark2.ui.dashboard

import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.HabitItem
import com.example.mark2.data.normalizeHabitName
import com.example.mark2.ui.components.MarkGlassDialog
import com.example.mark2.ui.theme.LocalMarkColors

/**
 * Launches the native Android [TimePickerDialog], honoring the device's 12h/24h locale setting
 * and matching the active light/dark theme.
 */
fun showNativeTimePicker(
    context: Context,
    isDark: Boolean,
    initialHour: Int,
    initialMinute: Int,
    onTimeSelected: (hour24: Int, minute: Int) -> Unit
) {
    val is24Hour = ScheduleTimeFormatter.isDevice24Hour(context)
    val themeResId = if (isDark) {
        android.R.style.Theme_DeviceDefault_Dialog_Alert
    } else {
        android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    }
    TimePickerDialog(
        context,
        themeResId,
        { _, hourOfDay, minute ->
            onTimeSelected(hourOfDay, minute)
        },
        initialHour.coerceIn(0, 23),
        initialMinute.coerceIn(0, 59),
        is24Hour
    ).show()
}

@Composable
fun HabitScheduleDialog(
    existingHabit: HabitItem?,
    onDismiss: () -> Unit,
    onSave: (name: String, target: Int, reminderTime: String) -> Unit
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val is24Hour = remember(context) { ScheduleTimeFormatter.isDevice24Hour(context) }

    var habitName by remember(existingHabit) {
        mutableStateOf(normalizeHabitName(existingHabit?.name.orEmpty()))
    }
    var habitTarget by remember(existingHabit) {
        mutableIntStateOf((existingHabit?.target ?: 5).coerceIn(1, 7))
    }
    var reminderTime by remember(existingHabit) {
        mutableStateOf(existingHabit?.reminderTime.orEmpty())
    }

    val normalizedPreview = normalizeHabitName(habitName)

    MarkGlassDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existingHabit != null) "Habit Schedule" else "Add Habit",
                color = colors.inkPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        actions = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.inkMuted)
            }
            TextButton(
                enabled = normalizedPreview.isNotBlank(),
                onClick = {
                    onSave(normalizedPreview, habitTarget, reminderTime)
                }
            ) {
                Text(
                    text = if (existingHabit != null) "Save" else "Add Habit",
                    color = colors.accentPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = habitName,
                onValueChange = { habitName = it },
                label = { Text("Habit Name") },
                placeholder = { Text("e.g., Reading, Morning Walk, Mobility") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.inkPrimary,
                    unfocusedTextColor = colors.inkPrimary,
                    focusedContainerColor = colors.glassInput,
                    unfocusedContainerColor = colors.glassInput,
                    focusedBorderColor = colors.accentPrimary,
                    unfocusedBorderColor = colors.borderSubtle,
                    cursorColor = colors.accentPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Days / week", color = colors.inkSecondary, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(3, 4, 5, 7).forEach { target ->
                            val selected = habitTarget == target
                            Surface(
                                color = if (selected) colors.activePillBg else colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.activePillBg else colors.borderSubtle
                                ),
                                modifier = Modifier.clickable { habitTarget = target }
                            ) {
                                Text(
                                    text = "${target}x",
                                    color = if (selected) colors.activePillInk else colors.inkSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SCHEDULE TIME",
                            color = colors.inkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        if (reminderTime.isNotBlank()) {
                            Text(
                                text = "Clear",
                                color = colors.accentPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { reminderTime = "" }
                            )
                        }
                    }

                    val timeDisplayText = if (reminderTime.isNotBlank()) {
                        "⏰ ${ScheduleTimeFormatter.formatTimeStringForDisplay(reminderTime, is24Hour)}"
                    } else {
                        "⏰ Tap to choose time"
                    }

                    Surface(
                        color = colors.glassInput,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (reminderTime.isNotBlank()) colors.accentPrimary.copy(alpha = 0.55f) else colors.borderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Schedule Time" }
                            .clickable {
                                val parsed = ScheduleTimeFormatter.parseTimeString(reminderTime)
                                val initHour = parsed?.first ?: 8
                                val initMin = parsed?.second ?: 0
                                showNativeTimePicker(
                                    context = context,
                                    isDark = colors.isDark,
                                    initialHour = initHour,
                                    initialMinute = initMin
                                ) { hour24, minute ->
                                    reminderTime = ScheduleTimeFormatter.formatCanonical24h(hour24, minute)
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = timeDisplayText,
                                color = if (reminderTime.isNotBlank()) colors.inkPrimary else colors.inkMuted,
                                fontSize = 13.sp,
                                fontWeight = if (reminderTime.isNotBlank()) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = "Change",
                                color = colors.accentPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
    }
}
