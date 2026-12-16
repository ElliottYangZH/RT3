package com.elliottyangzh.rt3.di

import com.elliottyangzh.rt3.asr.SherpaOnnxRecognizer
import com.elliottyangzh.rt3.asr.SpeechRecognizer
import com.elliottyangzh.rt3.translation.TextTranslator
import com.elliottyangzh.rt3.translation.FreeTranslator
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {

    @Binds
    @Singleton
    abstract fun bindSpeechRecognizer(impl: SherpaOnnxRecognizer): SpeechRecognizer

    @Binds
    @Singleton
    abstract fun bindTextTranslator(impl: FreeTranslator): TextTranslator
}
