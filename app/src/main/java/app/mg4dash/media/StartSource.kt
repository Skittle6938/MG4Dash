package app.mg4dash.media

/** The audio source at startup (setting "start_source"): any stored number gives one, unknown ones automatic. */
enum class StartSource { AUTO, CAR, RADIO, BT, USB, PROJECTION;
    companion object { fun of(i: Int): StartSource = entries.getOrElse(i) { AUTO } }
}
