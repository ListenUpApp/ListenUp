package com.calypsan.listenup.web.design

/** A [ShowActionToast] that shows nothing: it hands each toast to [onShow], and taking one down does nothing. */
internal fun recordedToasts(onShow: (String, ToastTone, ToastAction) -> Unit = { _, _, _ -> }): ShowActionToast =
    ShowActionToast { text, tone, action ->
        onShow(text, tone, action)
        val dismiss: DismissToast = {}
        dismiss
    }
