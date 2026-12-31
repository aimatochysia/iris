package io.github.aimatochysia.iris

import io.github.aimatochysia.iris.Motion.*

/** The scenes a new install starts with. Ids are fixed so that the default rules can point at them. */
fun presets(): MutableList<Scene> {
    fun l(name: String, m: Motion, pics: String, n: Int, size: ClosedFloatingPointRange<Float>, speed: ClosedFloatingPointRange<Float>, more: Layer.() -> Unit = {}) =
        Layer(name, m, pics.split(' '), n, size.start, size.endInclusive, speed.start, speed.endInclusive).apply(more)
    fun Layer.see(r: ClosedFloatingPointRange<Float>) { alphaMin = r.start; alphaMax = r.endInclusive }
    fun s(id: String, name: String, len: Float, card: Card, vararg ls: Layer) = Scene(name, len, card, ls.toMutableList(), id)
    val pill = Card.PILL; val card = Card.CARD
    return mutableListOf(
        s("clouds", "Drifting clouds", 7f, pill, l("Clouds", DRIFT, "☁️", 11, 22f..78f, 1f..1.5f) { linger = .75f; stagger = .55f; sway = .3f; see(.5f..1f) }).apply { uneven = .6f },
        s("pixel-clouds", "Pixel clouds", 8f, pill,
            l("Far", DRIFT, "art-small-cloud-1 art-small-cloud-2 art-small-cloud-3", 16, 6f..10f, .8f..1f) { linger = .6f; stagger = .5f; see(.3f..0.75f) },
            l("Middle", DRIFT, "art-semi-small-cloud-1 art-semi-small-cloud-2", 8, 18f..28f, 1f..1.2f) { linger = .65f; stagger = .5f; see(.45f..1f) },
            l("Near", DRIFT, "art-medium-cloud-1 art-medium-cloud-2", 4, 42f..60f, 1.1f..1.4f) { linger = .7f; stagger = .55f; see(.55f..1f) },
            l("Front", DRIFT, "art-big-cloud", 2, 80f..110f, 1.3f..1.6f) { linger = .7f; stagger = .6f; see(.7f..1f) }).apply { uneven = .9f },
        s("rain", "Rain", 5f, pill, l("Drops", STREAM, "💧", 60, 4f..9f, .8f..1.6f) { dir = 96f; face = true }),
        s("rain-up", "Rain, going up", 5f, pill, l("Drops", STREAM, "💧", 60, 4f..9f, .7f..1.4f) { dir = 270f; face = true }),
        s("bubbles", "Bubbles", 7f, card, l("Bubbles", FLOAT, "🫧", 24, 8f..28f, .8f..1.7f) { dir = 270f; sway = .8f }),
        s("blink", "Blinking stars", 5f, pill, l("Stars", BLINK, "⭐ ✨ 🌟", 26, 5f..16f, .8f..1.8f)),
        s("zoom", "Zoom through", 5f, card, l("Stars", ZOOM, "⭐ 💫 🚀", 32, 9f..22f, .7f..1.3f) { spin = .3f }),
        s("petals", "Petals on the wind", 7f, pill, l("Petals", STREAM, "🌸 🌺", 42, 5f..13f, .28f..0.5f) { dir = 55f; vary = 14f; sway = 1f; spin = .5f }),
        s("fireworks", "Fireworks", 6f, pill, l("Sparks", BURST, "⭐ ✨ 🎉", 120, 4f..9f, 1f..1f) { dir = 90f; easeIn = .1f }),
        s("comet", "Edge comet", 5f, pill, l("Comet", EDGE, "🌟 ✨", 36, 9f..12f, 1.6f..1.6f) { stagger = 1f }),
        s("storm", "Storm", 6f, card,
            l("Rain", STREAM, "💧", 70, 3f..7f, 1.2f..2f) { dir = 104f; face = true; delay = .5f; see(.6f..1f) },
            l("Lightning", BLINK, "⚡", 3, 22f..36f, 1.6f..2.4f) { area = Area.TOP; delay = .8f },
            l("Clouds", DRIFT, "🌩️ ☁️", 8, 45f..80f, 1f..1.2f) { linger = .9f; stagger = .25f; area = Area.TOP }),
        s("heart", "Heartbeat", 5f, card,
            l("Big heart", PULSE, "❤️", 1, 54f..54f, 1.2f..1.2f),
            l("Small hearts", FLOAT, "💖 💜", 18, 5f..11f, 1.2f..2.2f) { dir = 270f; sway = .7f; delay = .4f }),
        s("lanterns", "Lanterns", 8f, pill,
            l("Lanterns", FLOAT, "🏮", 12, 11f..26f, .6f..1.1f) { dir = 276f; sway = .5f },
            l("Sparkles", BLINK, "✨", 14, 3f..7f, .6f..1.2f)),
        s("snow", "Snowfall", 7f, pill, l("Snow", STREAM, "❄️", 50, 3f..9f, .2f..0.45f) { dir = 100f; sway = .9f; spin = .3f }),
        s("leaves", "Leaf swirl", 6f, pill, l("Leaves", SWIRL, "🍁 🍂 🍃", 24, 8f..16f, .8f..1.2f) { spin = .4f }),
        s("orbit", "Icon orbit", 5f, card,
            Layer("App icon", ORBIT, listOf(APP_ICON), 7, 11f, 15f, sway = .5f),
            l("Sparkles", BLINK, "✨", 14, 4f..10f, 1f..2f) { tint = "app" }),
        s("night", "Night sky", 7f, pill,
            l("Stars", BLINK, "⭐ ✨", 30, 2f..7f, .4f..0.9f) { see(.5f..1f) },
            l("Shooting stars", DRIFT, "🌟", 5, 6f..10f, 2.6f..3.6f) { dir = 28f; linger = 0f; stagger = 1f; area = Area.TOP; easeIn = .2f; easeOut = .3f },
            l("Moon", PULSE, "🌙", 1, 22f..22f, .2f..0.2f) { area = Area.TOP }),
    )
}

fun presetBands() = mutableListOf(Band(6 * 60, "clouds"), Band(11 * 60, "bubbles"), Band(17 * 60, "lanterns"), Band(21 * 60, "night"))
fun presetRules() = mutableListOf(Rule(Test.WORD, "urgent", "storm"))

/** Pictures that come with the app, in assets/art. Pixel art is stored at its real size, one dot per pixel. */
val ART = listOf("art-big-cloud", "art-medium-cloud-1", "art-medium-cloud-2", "art-semi-small-cloud-1", "art-semi-small-cloud-2", "art-small-cloud-1", "art-small-cloud-2", "art-small-cloud-3")
val EMOJI = "☁️ ⛅ 🌧️ 🌩️ 💧 💦 🫧 ❄️ ⛄ ⭐ 🌟 ✨ 💫 🌙 ☀️ ⚡ 🔥 🌈 🌸 🌺 🍃 🍂 🍁 🍀 ❤️ 💖 💜 💬 🎈 🎉 🏮 🎵 🔔 🦋 🐟 🐝 👻 🍕 ⚽ 🚀".split(' ')
