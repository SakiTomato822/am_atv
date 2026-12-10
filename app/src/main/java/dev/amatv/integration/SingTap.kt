package dev.amatv.integration

import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

/**
 * MusicKit has no audio tap, but its renderer hands decoded PCM to an audio sink behind an interface. The sink
 * is wrapped here so every buffer passes [SingFilter] on its way to the speaker; nothing is buffered, so the
 * song and its lyrics stay in step.
 */
internal object SingTap {
    /** 0 leaves the song alone, 1 is full strength and [SingFilter.MAX_STRENGTH] the stronger step above it. */
    @Volatile var amount = 0f

    private const val TAG = "AMATV-Sing"
    private const val RENDERER = "com.apple.android.music.playback.e.g"
    private const val PCM_16BIT = 2
    /** AudioSink.reset() in the SDK's ExoPlayer build (play=a, handleDiscontinuity=b, ..., pause=h, reset=i). */
    private const val SINK_RESET = "i"
    private val filter = SingFilter()

    /** Returns false while the player has not built its renderer yet. */
    fun attach(controller: Any): Boolean {
        val renderer = findRenderer(controller) ?: return false
        val field = renderer.javaClass.getDeclaredField("t").apply { isAccessible = true }
        val sink = field.get(renderer)
        if (Proxy.isProxyClass(sink.javaClass)) return true
        var sampleRate = 44_100
        var stereo16 = false
        var lastTimeUs = Long.MIN_VALUE
        var filtering = false
        var buffers = 0
        field.set(renderer, Proxy.newProxyInstance(field.type.classLoader, arrayOf(field.type)) { _, method, args ->
            val values = args ?: emptyArray()
            if (values.size == 8) {
                // configure(mime, channels, sampleRate, encoding, ...)
                sampleRate = values[2] as Int
                stereo16 = values[1] == 2 && values[3] == PCM_16BIT
                filter.reset()
                Log.i(TAG, "format channels=${values[1]} rate=$sampleRate encoding=${values[3]}")
            } else if (values.isEmpty() && method.name == SINK_RESET) {
                // A seek or a new item flushes the sink; what the filter holds belongs to the old position.
                filter.reset()
            } else if (values.size == 2 && values[0] is ByteBuffer) {
                // The sink is offered the same buffer again until it has taken all of it.
                val timeUs = values[1] as Long
                val strength = amount
                if (timeUs != lastTimeUs && stereo16) {
                    if (strength > 0f) {
                        filter.process(values[0] as ByteBuffer, sampleRate, strength)
                        if (++buffers % 20 == 0) {
                            Log.i(TAG, "amount=$strength gate=${"%.2f".format(filter.gate)} cut=${"%.2f".format(filter.meanCut)}")
                        }
                    } else if (filtering) {
                        filter.reset()
                    }
                    filtering = strength > 0f
                }
                lastTimeUs = timeUs
            }
            try {
                method.invoke(sink, *values)
            } catch (error: InvocationTargetException) {
                throw error.targetException
            }
        })
        Log.i(TAG, "attached")
        return true
    }

    /** The renderer sits a few private fields below the controller; walk MusicKit's own objects to it. */
    private fun findRenderer(controller: Any): Any? {
        val seen = java.util.IdentityHashMap<Any, Unit>()
        val queue = ArrayDeque<Any>().apply { add(controller) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (seen.put(current, Unit) != null) continue
            if (current.javaClass.name == RENDERER) return current
            when (current) {
                is Array<*> -> current.filterNotNull().forEach(queue::add)
                is Collection<*> -> current.filterNotNull().forEach(queue::add)
                else -> {
                    var type: Class<*>? = current.javaClass
                    while (type != null && type.name.isMusicKit()) {
                        for (field in type.declaredFields) {
                            if (Modifier.isStatic(field.modifiers) || field.type.isPrimitive) continue
                            field.isAccessible = true
                            val value = field.get(current) ?: continue
                            val name = (value.javaClass.componentType ?: value.javaClass).name
                            if (name.isMusicKit() || value is Collection<*>) queue.add(value)
                        }
                        type = type.superclass
                    }
                }
            }
        }
        return null
    }

    private fun String.isMusicKit() = startsWith("com.apple.android.music") || startsWith("com.a.a.a")
}
