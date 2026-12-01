package io.stamethyst.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.steam.SteamStsOwnershipService
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog

@Composable
internal fun SteamUnownedGameWarningDialog() {
    val notice by SteamStsOwnershipService.unownedNotice.collectAsState()
    if (notice == null) return

    val affectedFeatures = listOf(
        stringResource(R.string.steam_unowned_game_feature_cloud_save),
        stringResource(R.string.steam_unowned_game_feature_achievements),
        stringResource(R.string.steam_unowned_game_feature_leaderboards),
        stringResource(R.string.steam_unowned_game_feature_presence),
        stringResource(R.string.steam_unowned_game_feature_workshop),
    )

    AlertDialog(
        onDismissRequest = SteamStsOwnershipService::dismissUnownedNotice,
        title = { Text(stringResource(R.string.steam_unowned_game_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.steam_unowned_game_dialog_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    affectedFeatures.forEach { feature ->
                        Text(
                            text = "• $feature",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = SteamStsOwnershipService::dismissUnownedNotice) {
                Text(stringResource(R.string.steam_unowned_game_dialog_confirm))
            }
        },
    )
}
