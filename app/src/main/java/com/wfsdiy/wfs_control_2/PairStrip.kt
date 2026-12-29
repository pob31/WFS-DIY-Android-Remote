package com.wfsdiy.wfs_control_2

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import com.wfsdiy.wfs_control_2.localization.loc

/**
 * Two processors, a main one and a backup: which of them is there, what each says it
 * is, which one is shown, what the operator should know, and the command that fits.
 * Only with a backup address in the Network settings; with one processor there is no
 * strip.
 */
@Composable
fun PairStrip(
    state: OscService.PairState,
    onCommand: (processor: Processor, command: String) -> Unit
) {
    if (!state.paired) return

    var pending by remember { mutableStateOf<PairCommand?>(null) }

    // Called what it says it is: two addresses typed the wrong way round still read true
    val roles = rolesBySlot(state.main.status?.role, state.backup.status?.role)

    @Composable
    fun nameOf(processor: Processor): String {
        val role = if (processor == Processor.MAIN) roles.first else roles.second
        return loc(if (role == "main") "remote.pair.main" else "remote.pair.backup")
    }

    @Composable
    fun wordOf(command: String) = loc(when (command) {
        "keep" -> "remote.pair.keep"
        "realign" -> "remote.pair.realign"
        else -> "remote.pair.takeOver"
    })

    pending?.let { asked ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("${wordOf(asked.command)}: ${nameOf(asked.processor)}") },
            text = {
                Text(when (asked.command) {
                    "keep" -> loc("remote.pair.confirmKeep", "processor" to nameOf(asked.processor))
                    "realign" -> loc("remote.pair.confirmRealign")
                    else -> loc("remote.pair.confirmTakeOver", "processor" to nameOf(asked.processor))
                })
            },
            confirmButton = {
                TextButton(onClick = {
                    onCommand(asked.processor, asked.command)
                    pending = null
                }) { Text(wordOf(asked.command)) }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(loc("common.cancel")) }
            }
        )
    }

    @Composable
    fun Chips() {
        for (processor in Processor.values()) {
            val of = state.of(processor)
            val status = of.status
            val stateKey = when {
                !of.heard -> "notHeard"
                status == null -> "noRole"
                else -> status.state
            }
            val dot = when {
                !of.heard -> Color(0xFFFF0000)
                status == null || status.sending ->
                    if (status?.state == "bothSending") Color(0xFFFF0000) else Color(0xFF00FF00)
                status.state == "waiting" -> Color(0xFFFFA000)
                else -> Color(0xFF2E7D32)       // follows: there, and holding
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(10.dp).background(dot, CircleShape))
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "${nameOf(processor)}: ${loc("remote.pair.state.$stateKey")}",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = if (processor == state.shown) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }

    }

    @Composable
    fun RowScope.NoteAndCommands() {
        // What to know: the alarm of the one shown, else the other one's, else whether the two agree
        val shown = state.of(state.shown).status
        val other = state.of(state.shown.other()).status
        val statuses = listOfNotNull(shown, other)
        val alarm = statuses.firstOrNull { it.alarm.isNotEmpty() }?.alarm
        val note = alarm ?: when {
            statuses.any { it.linked && it.inStep == 0 } -> loc("remote.pair.differs")
            statuses.any { it.linked && it.inStep == 1 } -> loc("remote.pair.sameShow")
            else -> ""
        }
        Text(
            text = note,
            color = if (alarm != null || note == loc("remote.pair.differs")) Color(0xFFFFA000) else Color(0xFFB0B0B0),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        val commands = fittingPairCommands(
            state.main.status, state.main.heard, state.backup.status, state.backup.heard
        )
        for (command in commands) {
            Button(
                onClick = { pending = command },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A3A3A), contentColor = Color.White),
                shape = RoundedCornerShape(4.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp)
            ) {
                Text(
                    text = if (command.command == "realign") wordOf(command.command)
                           else "${wordOf(command.command)}: ${nameOf(command.processor)}",
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
    }

    // One row where there is room for it (a tablet), two on a narrow screen: the alarm
    // is a sentence, and the buttons must stay whole
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1C1C))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        if (maxWidth >= 840.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Chips()
                NoteAndCommands()
            }
        } else {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) { Chips() }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) { NoteAndCommands() }
            }
        }
    }
}
