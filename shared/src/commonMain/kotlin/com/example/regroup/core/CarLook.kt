package com.example.regroup.core

import com.russhwolf.settings.Settings

/** The shape a car is drawn in on the map, seen from above. */
enum class CarBody(val label: String) {
    SEDAN("Sedan"),
    HATCHBACK("Hatchback"),
    SUV("SUV / 4x4"),
    COUPE("Coupe / sports"),
    CONVERTIBLE("Convertible"),
    WAGON("Wagon"),
    PICKUP("Pickup"),
    VAN("Van / MPV"),
    MOTORBIKE("Motorbike"),
}

/** The paint a car is drawn in. [hex] is the colour on the map. */
enum class CarPaint(val label: String, val hex: String) {
    WHITE("White", "#F4F5F6"),
    SILVER("Silver", "#B8BDC3"),
    GREY("Grey", "#6B7178"),
    BLACK("Black", "#25282C"),
    RED("Red", "#D32F3C"),
    BLUE("Blue", "#2A5BD7"),
    GREEN("Green", "#2E8B57"),
    YELLOW("Yellow", "#F2C230"),
    ORANGE("Orange", "#EF7A22"),
    BROWN("Brown / beige", "#A17C55"),
    PURPLE("Purple", "#7A4FC8"),
}

/**
 * How a driver's car looks on the map: a shape and a paint colour. [paint] is null when it isn't
 * known (a driver whose app is older, or whose car name names no colour); it's then drawn in a
 * neutral grey.
 *
 * Nothing about it is stored on the server: each phone keeps its own look ([MyCarLook]) and sends
 * it to the convoy when it joins. Until a car's look arrives, its shape is guessed from the car name
 * the driver gave ([guess]).
 */
data class CarLook(val body: CarBody, val paint: CarPaint? = null) {
    /** As sent over the convoy channel: "hatchback:red", or "sedan:" with no colour. */
    fun encode(): String = "${body.name.lowercase()}:${paint?.name?.lowercase().orEmpty()}"

    companion object {
        /** A look sent over the convoy channel, or null if it makes no sense (from an untrusted phone). */
        fun decode(text: String): CarLook? {
            val parts = text.trim().split(':')
            if (parts.size != 2) return null
            val body = CarBody.entries.firstOrNull { it.name.equals(parts[0], ignoreCase = true) } ?: return null
            val paint = if (parts[1].isEmpty()) null else CarPaint.entries.firstOrNull { it.name.equals(parts[1], ignoreCase = true) } ?: return null
            return CarLook(body, paint)
        }

        /** The look guessed from a car name such as "red Mazda MX-5": its shape, and its colour if named. */
        fun guess(car: String): CarLook = CarLook(guessBody(car), guessPaint(car))

        /**
         * The shape of [car] from its name: words like "SUV" or "wagon", or a well-known model
         * ("Honda Vezel" is an SUV, "Toyota Hilux" a pickup). A sedan when nothing matches.
         */
        fun guessBody(car: String): CarBody {
            val words = normalise(car)
            if (words.isBlank()) return CarBody.SEDAN
            return BODY_WORDS.firstOrNull { (_, keys) -> keys.any { words.contains(" $it ") } }?.first ?: CarBody.SEDAN
        }

        /** The colour named in [car] ("white Honda Jazz"), or null. */
        fun guessPaint(car: String): CarPaint? {
            val words = normalise(car)
            return PAINT_WORDS.firstOrNull { (_, keys) -> keys.any { words.contains(" $it ") } }?.first
        }

        // Lower case, letters and digits only, words separated by single spaces, padded so every
        // key can be matched as whole words: "Mazda CX-5" -> " mazda cx 5 ".
        private fun normalise(s: String): String =
            " " + s.lowercase().replace('é', 'e').replace(Regex("[^a-z0-9]+"), " ").trim() + " "

        private fun keys(vararg k: String) = k.map { normalise(it).trim() }

        // Checked in this order: a "Mini Countryman" is an SUV before it's a Mini, a "Honda Civic
        // Type R" a hatchback before it's a Civic.
        private val BODY_WORDS: List<Pair<CarBody, List<String>>> = listOf(
            CarBody.MOTORBIKE to keys(
                "motorbike", "motorcycle", "motor bike", "bike", "scooter", "vespa", "ducati", "harley", "kawasaki",
                "ktm", "triumph", "aprilia", "ninja", "cbr", "mt-07", "mt-09", "yzf", "r15", "gsx", "hayabusa", "rebel 500",
            ),
            CarBody.PICKUP to keys(
                "pickup", "pick-up", "pick up", "ute", "hilux", "ranger", "navara", "triton", "d-max", "dmax", "bt-50",
                "tacoma", "tundra", "f-150", "f150", "silverado", "ram 1500", "amarok", "raptor", "cybertruck", "gladiator",
            ),
            CarBody.VAN to keys(
                "van", "minivan", "mpv", "people carrier", "alphard", "vellfire", "serena", "sienna", "odyssey", "carnival",
                "sedona", "staria", "starex", "hiace", "transporter", "multivan", "v-class", "v class", "previa", "estima",
                "noah", "voxy", "freed", "stepwgn", "step wgn", "innova", "touran", "zafira", "sharan", "combi",
            ),
            CarBody.CONVERTIBLE to keys(
                "convertible", "cabrio", "cabriolet", "roadster", "spider", "spyder", "mx-5", "mx5", "miata", "boxster",
                "z4", "slk", "slc", "s2000", "elise", "barchetta", "volante",
            ),
            CarBody.WAGON to keys(
                "wagon", "estate", "touring", "avant", "variant", "sportwagon", "sports tourer", "shooting brake",
                "allroad", "levorg", "v60", "v90",
            ),
            CarBody.SUV to keys(
                "suv", "4x4", "4wd", "crossover", "countryman", "bmw x1", "bmw x2", "bmw x3", "bmw x4", "bmw x5", "bmw x6",
                "bmw x7", "x1", "x3", "x5", "x7", "ix", "q2", "q3", "q5", "q7", "q8", "e-tron", "gla", "glb", "glc", "gle",
                "gls", "g-class", "g63", "eqa", "eqb", "eqc", "cr-v", "crv", "hr-v", "hrv", "zr-v", "wr-v", "vezel", "rav4",
                "rav 4", "harrier", "land cruiser", "landcruiser", "prado", "fortuner", "rush", "raize", "c-hr", "chr",
                "corolla cross", "yaris cross", "bz4x", "cx-3", "cx-30", "cx-5", "cx-8", "cx-9", "cx-60", "cx-90",
                "forester", "outback", "xv", "crosstrek", "tucson", "santa fe", "kona", "creta", "venue", "palisade",
                "ioniq 5", "sportage", "sorento", "seltos", "niro", "ev6", "ev9", "x-trail", "xtrail", "qashqai", "juke",
                "kicks", "tiguan", "touareg", "t-roc", "t-cross", "id.4", "id 4", "macan", "cayenne", "range rover",
                "defender", "discovery", "evoque", "velar", "model x", "model y", "outlander", "pajero", "eclipse cross",
                "asx", "ateca", "tarraco", "kodiaq", "karoq", "jeep", "wrangler", "cherokee", "compass", "xc40", "xc60",
                "xc90", "lexus ux", "lexus nx", "lexus rx", "lexus lx", "urus", "bentayga", "cullinan", "atto 3", "seal u",
                "ativa", "aruz", "proton x50", "proton x70", "proton x90", "x50", "x70", "ecosport", "everest", "escape",
                "kuga", "puma", "explorer", "bronco", "4runner", "duster", "captur", "koleos", "3008", "5008", "2008",
                "mg zs", "mg hs", "tiggo", "jolion", "haval", "jimny", "vitara", "levante", "stelvio", "purosangue",
            ),
            CarBody.COUPE to keys(
                "coupe", "fastback", "gt86", "gr86", "toyota 86", "brz", "370z", "350z", "nissan z", "fairlady", "gt-r", "gtr",
                "supra", "bmw m2", "bmw m4", "bmw m8", "m2", "m4", "lexus rc", "lc 500", "lc500", "911", "cayman",
                "corvette", "mustang", "camaro", "challenger", "f-type", "amg gt", "r8", "huracan", "aventador",
                "revuelto", "ferrari", "mclaren", "rx-7", "rx7", "rx-8", "rx8", "silvia", "s15", "180sx", "celica",
                "ae86", "audi tt", "rcz", "4 series", "420i", "430i", "440i", "lotus", "exige", "emira", "alpine a110",
                "integra", "prelude",
            ),
            CarBody.HATCHBACK to keys(
                "hatch", "hatchback", "type r", "golf", "polo", "fiesta", "focus", "yaris", "gr yaris", "gr corolla", "jazz",
                "honda fit", "swift", "mini", "cooper", "i10", "i20", "i30", "veloster", "ceed", "picanto", "kia rio",
                "micra", "nissan note", "march", "a35", "a45", "a180", "a200", "a250", "1 series", "118i", "120i",
                "m135i", "m140i", "audi a1", "s1", "clio", "megane", "208", "308", "corsa", "astra", "leaf", "zoe", "bmw i3",
                "id.3", "id 3", "dolphin", "myvi", "axia", "iriz", "mazda 2", "mazda2", "auris", "fabia", "scala", "ibiza",
                "leon", "abarth", "fiat 500", "aygo", "ioniq 6", "mg4",
            ),
            CarBody.SEDAN to keys("sedan", "saloon"),
        )

        private val PAINT_WORDS: List<Pair<CarPaint, List<String>>> = listOf(
            CarPaint.WHITE to keys("white", "pearl"),
            CarPaint.SILVER to keys("silver"),
            CarPaint.GREY to keys("grey", "gray", "gunmetal", "graphite", "nardo"),
            CarPaint.BLACK to keys("black"),
            CarPaint.RED to keys("red", "maroon", "burgundy", "crimson"),
            CarPaint.BLUE to keys("blue", "navy"),
            CarPaint.GREEN to keys("green"),
            CarPaint.YELLOW to keys("yellow", "gold"),
            CarPaint.ORANGE to keys("orange"),
            CarPaint.BROWN to keys("brown", "beige", "bronze", "champagne", "tan"),
            CarPaint.PURPLE to keys("purple", "violet"),
        )
    }
}

/**
 * Your own car's look, kept on this phone. A shape or colour you never picked is guessed from your
 * car's name, so a driver who typed "red Honda Jazz" is a red hatchback without doing anything.
 */
object MyCarLook {
    private const val BODY_KEY = "karte-car-body"
    private const val PAINT_KEY = "karte-car-paint"
    private val settings: Settings by lazy { Settings() }

    /** Every shape and colour, in picker order (for Swift, which can't list a Kotlin enum easily). */
    val bodies: List<CarBody> get() = CarBody.entries
    val paints: List<CarPaint> get() = CarPaint.entries

    /** Your look: what you picked, else what your car's name suggests. */
    fun current(car: String = MeetStore.myCar()): CarLook = resolve(car, pickedBody(), pickedPaint())

    /** The look for [car] with what was picked; anything not picked is guessed from the name. */
    fun resolve(car: String, body: CarBody?, paint: CarPaint?) = CarLook(body ?: CarLook.guessBody(car), paint ?: CarLook.guessPaint(car))

    /** The shape you picked, or null to go by your car's name. */
    fun pickedBody(): CarBody? = read(BODY_KEY)?.let { b -> CarBody.entries.firstOrNull { it.name == b } }

    /** The colour you picked, or null to go by your car's name. */
    fun pickedPaint(): CarPaint? = read(PAINT_KEY)?.let { p -> CarPaint.entries.firstOrNull { it.name == p } }

    /** Saves what you picked; null goes back to the guess from your car's name. */
    fun save(body: CarBody?, paint: CarPaint?) {
        write(BODY_KEY, body?.name)
        write(PAINT_KEY, paint?.name)
    }

    // No stored settings (unit tests on a plain JVM): nothing picked.
    private fun read(key: String): String? = runCatching { settings.getStringOrNull(key) }.getOrNull()

    private fun write(key: String, value: String?) {
        runCatching { if (value == null) settings.remove(key) else settings.putString(key, value) }
    }
}
