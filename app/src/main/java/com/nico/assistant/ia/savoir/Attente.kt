package com.nico.assistant.ia.savoir

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Un appel réseau bloquant qu'on peut lâcher : il finit seul, au plus tard à son propre délai,
 * sans faire attendre celui qui a annulé. `null` s'il échoue ou dépasse [delaiMs].
 */
internal suspend fun <T : Any> abandonnable(delaiMs: Long, appel: () -> T?): T? = withContext(Dispatchers.IO) {
    // Hors de Dispatchers.IO, un test à horloge simulée expirerait avant la réponse.
    withTimeoutOrNull(delaiMs) {
        suspendCancellableCoroutine<T?> { suite ->
            Dispatchers.IO.asExecutor().execute { suite.resumeWith(Result.success(runCatching(appel).getOrNull())) }
        }
    }
}
