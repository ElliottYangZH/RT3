package com.example.instantvoicetranslate.asr

/**
 * Caption mode for a session.
 *
 * LIVE_TRANSLATED shows revisable drafts while the speaker is still talking.
 * PHRASE_ONLY shows finalized originals only and never emits drafts.
 */
enum class CaptionMode { LIVE_TRANSLATED, PHRASE_ONLY }