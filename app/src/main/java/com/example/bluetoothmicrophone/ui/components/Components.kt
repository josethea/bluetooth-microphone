package com.example.bluetoothmicrophone.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.bluetoothmicrophone.R
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.DeviceKind

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
fun LabeledValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
fun OutputSelector(
    outputs: List<AudioDeviceRef>,
    selectedId: Int?,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.selectableGroup()) {
        outputs.forEach { device ->
            val selected = device.id == selectedId
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(device.id) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null, enabled = enabled)
                Text(
                    "${deviceDisplayName(device)} · ${deviceKindLabel(device.kind)}",
                    modifier = Modifier.padding(start = 12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
fun LevelMeter(fraction: Float, modifier: Modifier = Modifier) {
    val percent = (fraction * 100).toInt()
    val description = stringResource(R.string.meter_content_description, percent)
    LinearProgressIndicator(
        progress = { fraction },
        modifier = modifier
            .fillMaxWidth()
            .height(12.dp)
            .semantics { contentDescription = description },
    )
}

@Composable
fun deviceDisplayName(device: AudioDeviceRef): String =
    device.name.ifBlank { stringResource(R.string.device_unnamed) }

@Composable
fun deviceKindLabel(kind: DeviceKind): String = stringResource(
    when (kind) {
        DeviceKind.BLUETOOTH_A2DP -> R.string.kind_a2dp
        DeviceKind.BLE_SPEAKER -> R.string.kind_ble_speaker
        DeviceKind.BLE_HEADSET -> R.string.kind_ble_headset
        DeviceKind.BLUETOOTH_SCO -> R.string.kind_sco
        DeviceKind.BUILTIN_MIC -> R.string.kind_builtin_mic
        DeviceKind.BUILTIN_SPEAKER -> R.string.kind_builtin_speaker
        DeviceKind.BUILTIN_EARPIECE -> R.string.kind_earpiece
        DeviceKind.WIRED -> R.string.kind_wired
        DeviceKind.USB -> R.string.kind_usb
        DeviceKind.OTHER -> R.string.kind_other
    },
)
