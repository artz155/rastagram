package com.ayurust.app.debug.td

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * Direct JNA binding to TDLib's JSON interface (`libtdjson.so`).
 *
 * Only the five exported entry points are needed: the library owns one client
 * object and exchanges UTF-8 JSON. Returned strings point into a buffer that
 * TDLib recycles on the next call, so they are copied immediately and never
 * freed here.
 *
 * Debug-only: the library is packaged into the debug APK to measure TDLib's
 * size and behaviour before any production decision.
 */
internal interface TdJsonLibrary : Library {

    fun td_json_client_create(): Pointer?

    fun td_json_client_send(client: Pointer, request: String)

    fun td_json_client_receive(client: Pointer, timeout: Double): Pointer?

    fun td_json_client_execute(client: Pointer?, request: String): Pointer?

    fun td_json_client_destroy(client: Pointer)

    companion object {
        private val instance: TdJsonLibrary by lazy {
            Native.load(
                "tdjson",
                TdJsonLibrary::class.java,
                mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"),
            )
        }

        fun load(): TdJsonLibrary = instance

        /**
         * Copies a TDLib-owned C string.
         *
         * The pointer stays owned by TDLib and is released during the next
         * `receive`/`execute` call, so it must not be freed here.
         */
        fun takeString(pointer: Pointer?): String? =
            pointer?.getString(0, "UTF-8")
    }
}
