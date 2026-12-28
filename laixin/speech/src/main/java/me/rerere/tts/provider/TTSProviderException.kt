package me.rerere.tts.provider

class TTSProviderException(message: String, val statusCode: Int, cause: Throwable? = null) :
    java.io.IOException(message, cause)
