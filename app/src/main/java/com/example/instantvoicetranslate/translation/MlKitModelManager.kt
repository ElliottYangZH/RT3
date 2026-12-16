package com.example.instantvoicetranslate.translation

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Explicit provisioning and per-language readiness for ML Kit models.
 *
 * Downloads are driven from settings, never from the live caption path.
 */
@Singleton
class MlKitModelManager @Inject constructor() {

    private val remoteModelManager = RemoteModelManager.getInstance()

    private val _downloaded = MutableStateFlow<Set<String>>(emptySet())
    val downloaded: StateFlow<Set<String>> = _downloaded.asStateFlow()

    /** Refresh the installed-language set from the model manager. */
    suspend fun refresh(): Set<String> {
        val models = remoteModelManager
            .getDownloadedModels(TranslateRemoteModel::class.java)
            .await()
        val codes = models.map { it.language }.toSet()
        _downloaded.value = codes
        return codes
    }

    fun isReady(language: String): Boolean = _downloaded.value.contains(language)

    suspend fun download(language: String): Result<Unit> = runCatching {
        val model = TranslateRemoteModel.Builder(language).build()
        remoteModelManager.download(model, DownloadConditions.Builder().build()).await()
        refresh()
        Unit
    }

    suspend fun delete(language: String): Result<Unit> = runCatching {
        val model = TranslateRemoteModel.Builder(language).build()
        remoteModelManager.deleteDownloadedModel(model).await()
        refresh()
        Unit
    }
}