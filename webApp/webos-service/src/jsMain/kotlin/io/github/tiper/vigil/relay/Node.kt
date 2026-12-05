package io.github.tiper.vigil.relay

import org.khronos.webgl.Int8Array

/** Node's `require`. */
external fun require(module: String): dynamic

/** A Node `Buffer` (a `Uint8Array`) as a Kotlin byte array, without copying. */
internal fun bytesOf(buffer: dynamic): ByteArray =
    Int8Array(buffer.buffer, buffer.byteOffset as Int, buffer.length as Int).unsafeCast<ByteArray>()

/** A Kotlin byte array as a Node `Buffer`, without copying. */
internal fun bufferOf(bytes: ByteArray): dynamic {
    val view = bytes.unsafeCast<Int8Array>()
    return js("Buffer").from(view.buffer, view.byteOffset, view.length)
}

/** A plain JS object with these properties. */
internal fun jsObject(vararg properties: Pair<String, Any?>): dynamic {
    val result: dynamic = js("({})")
    for ((name, value) in properties) result[name] = value
    return result
}
