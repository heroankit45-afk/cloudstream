package com.lagradost.cloudstream3.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.services.BackupWorkManager
import com.lagradost.cloudstream3.ui.settings.SettingsFragmentScreen.launchSafe
import com.lagradost.cloudstream3.utils.BackupUtils
import com.lagradost.cloudstream3.utils.BackupUtils.restorePrompt
import com.lagradost.cloudstream3.utils.UIHelper.navigate
import com.lagradost.cloudstream4.AppSettings
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.safefile.SafeFile
import com.mihon.presentation.settings.Preference
import com.mihon.presentation.settings.SearchableSettings
import com.mihon.presentation.settings.collectAsState
import kotlinx.collections.immutable.persistentListOf

object SettingsUpdatesScreen : SearchableSettings {
    @Composable
    override fun getTitleRes(): String = stringResource(R.string.pref_category_backup)

    @Composable
    override fun getPreferences(): List<Preference> {
        val settings = rememberAppSettings()

        // TODO Refactor entirely to use a different file path selector ect like QuickNovel
        val selectFileSelector =
            rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                // It lies, it can be null if file manager quits.
                if (uri == null) return@rememberLauncherForActivityResult
                val context = CloudStreamApp.context ?: return@rememberLauncherForActivityResult

                try {
                    val settings = AppSettings(context)
                    // RW perms for the path
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION

                    context.contentResolver.takePersistableUriPermission(uri, flags)

                    val filePath = SafeFile.fromUri(context, uri)?.filePath()
                    println("Selected URI path: $uri - Full path: $filePath")

                    // store the actual URI instead of the path due to permissions.
                    // filePath should only be used for cosmetic purposes.
                    val visual = filePath ?: uri.toString()
                    settings.backup.path.set(uri.toString())
                    settings.backup.visualPath.set(visual)
                } catch (t: Throwable) {
                    logError(t)
                }
            }

        val visualBackupPath by settings.backup.visualPath.collectAsState()

        // The backup frequency setting was removed, make sure no old periodic backup is left.
        LaunchedEffect(Unit) {
            BackupWorkManager.shutdown(CloudStreamApp.context)
        }
        return persistentListOf(
            Preference.PreferenceGroup(
                title = stringResource(R.string.pref_category_backup),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.backup_settings),
                        icon = painterResource(R.drawable.save_as_24px),
                        onClick = {
                            BackupUtils.backup(activity)
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.backup_path_title),
                        icon = painterResource(R.drawable.folder_24px),
                        subtitle = visualBackupPath,
                        onClick = {
                            // This is not a ListPreference because the old selection system is
                            // broken af. This needs to be refactored to QuickNovels download path
                            // system.
                            selectFileSelector.launchSafe(Uri.EMPTY)
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.restore_settings),
                        icon = painterResource(R.drawable.restore_page_24px),
                        onClick = {
                            activity?.restorePrompt()
                        }
                    ),
                )
            ),
            Preference.PreferenceGroup(
                title = stringResource(R.string.pref_category_extensions),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.automatic_plugin_updates),
                        icon = painterResource(R.drawable.extension_24px),
                        preference = settings.plugins.autoUpdate,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.block_popups),
                        subtitle = stringResource(R.string.block_popups_desc),
                        icon = painterResource(R.drawable.extension_off_24px),
                        preference = settings.plugins.blockPopups,
                    ),

                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.select_popup_extensions),
                        subtitle = stringResource(R.string.select_popup_extensions_summary),
                        icon = painterResource(R.drawable.extension_off_24px),
                        onClick = {
                            val act = activity ?: return@TextPreference
                            val installed = (com.lagradost.cloudstream3.plugins.PluginManager.getPluginsOnline().toList() +
                                com.lagradost.cloudstream3.plugins.PluginManager.getPluginsLocal().toList())
                                .distinctBy { it.filePath }
                                .sortedBy { it.internalName.lowercase() }
                            if (installed.isEmpty()) {
                                android.app.AlertDialog.Builder(act)
                                    .setMessage(R.string.no_popup_extensions)
                                    .setPositiveButton(android.R.string.ok, null)
                                    .show()
                            } else {
                                val blocked = settings.plugins.blockedPopupExtensions.get()
                                val labels = installed.map { plugin ->
                                    // Different repositories may contain extensions with the same name.
                                    if (installed.count { it.internalName == plugin.internalName } > 1)
                                        "${plugin.internalName} (${plugin.url ?: plugin.filePath})"
                                    else plugin.internalName
                                }.toTypedArray()
                                android.app.AlertDialog.Builder(act)
                                    .setTitle(R.string.select_popup_extensions)
                                    .setMultiChoiceItems(labels, installed.map { it.filePath in blocked }.toBooleanArray()) { _, index, checked ->
                                        val preference = settings.plugins.blockedPopupExtensions
                                        val current = preference.get()
                                        preference.set(if (checked) current + installed[index].filePath else current - installed[index].filePath)
                                    }
                                    .setPositiveButton(android.R.string.ok, null)
                                    .show()
                            }
                        }
                    ),

                    /*Preference.PreferenceItem.ListPreference(
                        title = stringResource(R.string.automatic_plugin_download),
                        subtitle = "%s\n" + stringResource(R.string.automatic_plugin_download_summary),
                        icon = painterResource(R.drawable.extention_renew2),
                        entries = AutoDownloadMode.entries.map { it.value }.sorted()
                            .zip(stringArrayResource((R.array.auto_download_plugin))).toMap(),
                        preference = settings.plugins.autoDownload
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.update_plugins),
                        subtitle = stringResource(R.string.update_plugins_manually),
                        icon = painterResource(R.drawable.extention_download),
                        onClick = {
                            ioSafe {
                                PluginManager.___DO_NOT_CALL_FROM_A_PLUGIN_manuallyReloadAndUpdatePlugins(
                                    activity ?: return@ioSafe
                                )
                            }
                        }
                    ),*/
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.test_extensions),
                        subtitle = stringResource(R.string.test_extensions_summary),
                        icon = painterResource(R.drawable.baseline_network_ping_24),
                        onClick = {
                            activity?.navigate(R.id.navigation_test_providers)
                        })
                )
            ),
        )
    }
}
