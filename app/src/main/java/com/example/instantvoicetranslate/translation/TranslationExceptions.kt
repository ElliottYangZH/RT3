package com.example.instantvoicetranslate.translation

/** The requested language is not supported by the translation engine. */
class UnsupportedLanguageException(val code: String) :
    Exception("Unsupported language: $code")

/** The language model is not installed. Downloads never run on the caption path. */
class ModelNotInstalledException(val code: String) :
    Exception("Model not installed: $code")