package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionSnapshotCodec
import fr.swisaif.tayef.domain.session.SnapshotStore
import kotlinx.coroutines.flow.first

/** Instantané de session dans un DataStore dédié : aucun secret, aucune URL de flux. */
class DataStoreSnapshotStore(private val store: DataStore<Preferences>) : SnapshotStore {

    private val key = stringPreferencesKey("snapshot")

    override suspend fun load(): SessionSnapshot? = SessionSnapshotCodec.decode(store.data.first()[key])

    override suspend fun save(snapshot: SessionSnapshot) {
        store.edit { it[key] = SessionSnapshotCodec.encode(snapshot) }
    }

    override suspend fun clear() {
        store.edit { it.remove(key) }
    }
}
