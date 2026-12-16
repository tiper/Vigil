package io.github.tiper.vigil.domain.model

/**
 * What to call an Android device: the name it was [given], unless that's blank or only its [model],
 * then its [bluetooth] name, then the model. A Huawei Y7 has the code `LDN-L21` as its given name
 * and `HUAWEI Y7 2018` over Bluetooth.
 */
fun deviceName(given: String?, bluetooth: String?, model: String): String =
    listOf(given, bluetooth).firstOrNull { !it.isNullOrBlank() && it != model } ?: model
