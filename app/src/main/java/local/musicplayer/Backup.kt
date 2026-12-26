package local.musicplayer

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor

/** Android's own backup, to the person's Google account. It stays off until they turn it on in Settings. */
class Backup : BackupAgent() {
    override fun onFullBackup(data: FullBackupDataOutput) {
        val moving = Build.VERSION.SDK_INT >= 28 && data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0 // straight to a new phone
        if (moving || getSharedPreferences("playlist", Context.MODE_PRIVATE).getBoolean("google backup", false)) super.onFullBackup(data)
    }
    override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) {}
    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) {}
}
