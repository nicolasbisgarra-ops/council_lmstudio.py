package io.trazo.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.SideEffect

/** Punto de prueba: avisa cada vez que una parte del editor se vuelve a componer. */
internal object EditorProbe {
    var onRecompose: ((String) -> Unit)? = null
    fun hit(name: String) { onRecompose?.invoke(name) }
}

@Composable
@NonSkippableComposable
internal fun Probe(name: String) {
    SideEffect { EditorProbe.hit(name) }
}
