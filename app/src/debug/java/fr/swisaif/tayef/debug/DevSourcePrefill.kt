package fr.swisaif.tayef.debug

import android.content.Context
import fr.swisaif.tayef.data.DevSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * Pré-remplissage du formulaire « Ajouter une source » avec la source de test locale du propriétaire (D9), **build debug
 * seulement** (la variante release a une implémentation vide : ce fichier n'existe pas dans l'APK release).
 *
 * Le fichier `dev-source.json` est poussé dans le stockage privé de l'application par `scripts/push-dev-source.ps1`
 * (`adb` + `run-as`) depuis `%USERPROFILE%\.iptv-dev\dev-source.json`, qui reste hors du dépôt. Rien n'est connecté, sauvegardé
 * ni journalisé : l'utilisateur appuie lui-même sur « Se connecter ». Fichier absent, illisible ou incomplet : aucun
 * pré-remplissage, sans erreur.
 */
object DevSourcePrefill {

    const val FILE_NAME = "dev-source.json"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun load(context: Context): DevSource? = withContext(Dispatchers.IO) {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.isFile) null else runCatching { parse(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    /** Lit `{"name","server","username","password"}` ; `null` si un des trois champs utiles manque ou est vide. */
    fun parse(text: String): DevSource? {
        val root = runCatching { json.parseToJsonElement(text.removePrefix("\uFEFF")) }.getOrNull() as? JsonObject ?: return null
        fun field(key: String): String? = (root[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val server = field("server") ?: return null
        val username = field("username") ?: return null
        val password = field("password") ?: return null
        return DevSource(server, username, password)
    }
}

