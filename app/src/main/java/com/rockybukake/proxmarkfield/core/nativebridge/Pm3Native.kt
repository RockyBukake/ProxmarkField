package com.rockybukake.proxmarkfield.core.nativebridge

fun interface Pm3StreamCallback {
    fun onChunk(chunk: ByteArray)
}

object Pm3Native {
    init {
        System.loadLibrary("pm3jni")
    }

    external fun nativeSetHome(dir: String)
    external fun nativeOpen(port: String?): Int
    external fun nativeClose(): Int
    external fun nativeIsOpen(): Boolean
    external fun nativeIsOffline(): Boolean
    external fun nativeSendInput(data: String): Int
    external fun nativeExecute(command: String, statusOut: IntArray): ByteArray
    external fun nativeExecuteStream(command: String, callback: Pm3StreamCallback): Int

    private external fun nativePortBytes(): ByteArray
    private external fun nativeVersionBytes(): ByteArray
    private external fun nativeLastErrorBytes(): ByteArray

    fun port(): String = nativePortBytes().decodeToString()
    fun version(): String = nativeVersionBytes().decodeToString()
    fun lastError(): String = nativeLastErrorBytes().decodeToString()
}
