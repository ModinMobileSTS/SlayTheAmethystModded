package io.stamethyst.config

import java.io.File

enum class CardArtPlaceholder(val value: String) {
    CARD_BG("card_bg"), BLACK("black"), BUILTIN("builtin"), CUSTOM("custom");

    companion object {
        val DEFAULT = CARD_BG
    }

    fun launchArgs(image: File): List<String> {
        val effective = if (this == CUSTOM && !image.isFile) DEFAULT else this
        return buildList {
            add("-Dramsaver.card_art.placeholder=${effective.value}")
            if (effective == CUSTOM) add("-Dramsaver.card_art.placeholder_file=${image.absolutePath}")
        }
    }
}
