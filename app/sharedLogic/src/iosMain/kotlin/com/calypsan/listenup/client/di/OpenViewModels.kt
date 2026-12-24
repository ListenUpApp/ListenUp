@file:OptIn(ExperimentalNativeApi::class)

package com.calypsan.listenup.client.di

import androidx.lifecycle.ViewModel
import com.calypsan.listenup.client.presentation.close
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference

/**
 * The view models Swift was given and hasn't closed. iOS has no `ViewModelStore`, so this is how a closing profile ends
 * those no screen owns, and any whose screen is slow to go: one left running would read a closed database.
 *
 * Main thread only, like the screens that ask for them.
 */
internal class OpenViewModels {
    private var given: List<WeakReference<ViewModel>> = []

    fun add(viewModel: ViewModel) {
        given = given.filter { it.value != null && it.value !== viewModel } + WeakReference(viewModel)
    }

    fun close(viewModel: ViewModel) {
        given = given.filter { it.value != null && it.value !== viewModel }
        viewModel.close()
    }

    fun closeAll() {
        val open = given.mapNotNull { it.value }
        given = []
        open.forEach { it.close() }
    }
}
