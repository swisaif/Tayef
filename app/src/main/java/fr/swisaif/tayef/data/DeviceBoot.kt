package fr.swisaif.tayef.data

import android.content.Context
import android.provider.Settings

/**
 * Identifiant du démarrage actuel de l'appareil (ticket #56) : le compteur de démarrages du système
 * (`Settings.Global.BOOT_COUNT`, Android 7.0+), qui change à chaque redémarrage de la box. `null` si l'appareil ne le
 * fournit pas : la restauration suit alors la seule règle des 2 h, comme avant.
 */
object DeviceBoot {
    fun id(context: Context): Long? = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT).toLong()
    } catch (e: Settings.SettingNotFoundException) {
        null
    } catch (e: SecurityException) {
        null
    }
}
