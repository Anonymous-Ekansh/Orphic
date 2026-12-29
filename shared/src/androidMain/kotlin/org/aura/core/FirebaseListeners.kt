package org.aura.core

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/** Explicit opt-in only. Reading the bundled options does not start Auth or Firestore. */
class FirebaseListeners(context: Context) {
    private val appContext = context.applicationContext
    private val options = FirebaseOptions.fromResource(appContext)
    val available get() = options != null
    private val lock = Mutex()
    private val app by lazy {
        FirebaseApp.getApps(appContext).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            ?: FirebaseApp.initializeApp(appContext, requireNotNull(options))
    }
    private val db by lazy {
        FirebaseFirestore.getInstance(app).apply {
            // Do not replay historical profile writes from an older disk cache.
            firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()
        }
    }

    suspend fun opened(profile: ListenerProfile, version: String) {
        if (!available || !profile.countEnabled) return
        lock.withLock {
            currentCoroutineContext().ensureActive()
            val auth = FirebaseAuth.getInstance(app)
            val user = auth.currentUser ?: requireNotNull(auth.signInAnonymously().await().user)
            check(user.isAnonymous)
            currentCoroutineContext().ensureActive()
            db.collection("listeners").document(user.uid)
                .set(profile.countFields(version, FieldValue.serverTimestamp())).await()
        }
    }
}
