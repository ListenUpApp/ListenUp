package com.calypsan.listenup.client.profile

import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

/**
 * What a long-lived object holds for one profile: each [held] value is made at its first use, as `lazy` would, and
 * [letGo] forgets them all, so the next use makes them again from the profile then open.
 */
internal class PerProfile {
    private val values = mutableListOf<Held<*>>()

    fun <T : Any> held(make: () -> T): ReadOnlyProperty<Any?, T> = Held(make).also { values += it }

    fun letGo() = values.forEach { it.forget() }

    private class Held<T : Any>(
        private val make: () -> T,
    ) : ReadOnlyProperty<Any?, T> {
        private var value: T? = null

        @Synchronized
        override fun getValue(
            thisRef: Any?,
            property: KProperty<*>,
        ): T = value ?: make().also { value = it }

        @Synchronized
        fun forget() {
            value = null
        }
    }
}
