package org.aura.core

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/** One write per foreground visit. No read or list permissions are needed on the device. */
class FirebaseListeners(context: Context) {
    private val configured = FirebaseApp.getApps(context).any { it.name == FirebaseApp.DEFAULT_APP_NAME }
    val available get() = configured
    private val signIn = Mutex()

    suspend fun opened(profile: ListenerProfile, version: String) {
        if (!available || !profile.sync) return
        val user = signIn.withLock {
            val auth = FirebaseAuth.getInstance()
            auth.currentUser ?: requireNotNull(auth.signInAnonymously().await().user)
        }
        check(user.isAnonymous)
        val payload = buildMap<String, Any> {
            put("name", profile.name)
            profile.nickname?.takeIf { it.isNotBlank() }?.let { put("nickname", it) }
            put("appVersion", version)
            put("lastActive", FieldValue.serverTimestamp())
        }
        // The SDK persists pending writes offline and retries them on reconnect.
        FirebaseFirestore.getInstance().collection("listeners").document(user.uid)
            .set(payload).await()
    }
}
