import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

abstract class PrepareDictionary : DefaultTask() {
    @get:Input
    abstract val sourceUrl: Property<String>

    @get:Input
    abstract val pairsUrl: Property<String>

    @get:Input
    abstract val englishUrl: Property<String>

    @get:Input
    abstract val scrabbleUrl: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val raw: String = URI(sourceUrl.get()).toURL().readText()
        val freqs = HashMap<String, Long>()
        val wordPattern = Regex("[a-z]+")
        raw.lineSequence().forEach { line: String ->
            val parts = line.trim().split(' ')
            if (parts.size != 2) return@forEach
            val word = parts[0]
            val freq = parts[1].toLongOrNull() ?: return@forEach
            if (!wordPattern.matches(word)) return@forEach
            if (word.length == 1 && word != "a" && word != "i") return@forEach
            freqs[word] = (freqs[word] ?: 0L) + freq
        }

        listOf(
            "don", "didn", "doesn", "isn", "wouldn", "couldn", "shouldn", "wasn",
            "weren", "hasn", "haven", "hadn", "aren", "ain", "mustn", "needn"
        ).forEach { stem -> freqs.remove(stem)?.let { freqs["$stem't"] = it } }
        freqs["can"]?.let { freqs["can't"] = it / 4 }
        freqs["won"]?.let {
            freqs["won't"] = it * 3 / 4
            freqs["won"] = it / 4
        }
        listOf(
            "dont", "im", "ll", "re", "ve", "didnt", "doesnt", "isnt", "cant", "wont",
            "ive", "youre", "thats", "whats", "lets"
        ).forEach { freqs.remove(it) }

        mapOf(
            "i'm" to 4_000_000L, "it's" to 3_000_000L, "that's" to 1_500_000L, "you're" to 1_200_000L,
            "i'll" to 900_000L, "i've" to 600_000L, "we're" to 500_000L, "they're" to 400_000L,
            "let's" to 450_000L, "what's" to 700_000L, "he's" to 600_000L, "she's" to 400_000L,
            "there's" to 500_000L, "you'll" to 250_000L, "we'll" to 250_000L, "i'd" to 400_000L,
            "you've" to 200_000L, "we've" to 150_000L, "you'd" to 150_000L, "they'll" to 80_000L,
            "who's" to 120_000L, "where's" to 100_000L, "how's" to 50_000L, "here's" to 120_000L,
            "it'll" to 60_000L, "y'all" to 20_000L, "would've" to 30_000L, "could've" to 25_000L,
            "should've" to 25_000L, "he'll" to 60_000L, "she'll" to 40_000L, "he'd" to 70_000L,
            "she'd" to 40_000L, "they'd" to 40_000L, "they've" to 50_000L
        ).forEach { (word, freq) -> freqs[word] = maxOf(freqs[word] ?: 0L, freq) }

        // The frequencies come from subtitles, which are full of abbreviations, foreign words, names and typos.
        fun wordsAt(url: String): Set<String> =
            URI(url).toURL().readText().lineSequence().map { it.trim().trimStart('\uFEFF').substringBefore(' ') }.toSet()
        val scrabble = wordsAt(scrabbleUrl.get())
        val verified = scrabble + wordsAt(englishUrl.get())
        val shortWords = (
            "a i am an as at be by do go he if in is it me my no of on or so to up us we " +
                "ah aw eh em ex ha hi hm la ma oh ok ow pa uh um ya yo cd dj dr hq id jr mr pc pm pr tv uk vs " +
                "app atm bbc ceo cia dna dvd etc fbi fyi gps hiv lol mmm mrs ufo usa vip abc aka bbq cnn mri nbc phd suv"
            ).split(' ').toSet()
        val modernWords = "uber emoji hashtag aiden aidan hailey".split(' ').toSet()
        val common = freqs.entries.sortedByDescending { it.value }.take(100).map { it.key }.filter { it.length > 1 }.toSet()
        fun isMisspelling(word: String, freq: Long) = Regex("(.)\\1\\1").containsMatchIn(word) ||
            (2..word.length - 2).any { word.take(it) in common && word.drop(it) in common } ||
            word.indices.any { word[it] == 'i' && (freqs[word.replaceRange(it, it + 1, "l")] ?: 0L) > freq * 20 }
        val unwanted = freqs.filterNot { (word, freq) ->
            when {
                '\'' in word || word in shortWords || word in modernWords -> true
                word.length <= 2 -> false
                word.length == 3 -> word in scrabble || word in verified && freq >= 3000
                else -> word in verified || freq >= 1000 && !isMisspelling(word, freq)
            }
        }
        freqs.keys.removeAll(unwanted.keys)

        val out = outputDir.get().file("words.tsv").asFile
        out.parentFile.mkdirs()
        out.bufferedWriter().use { writer ->
            freqs.entries.sortedByDescending { it.value }.forEach { (word, freq) ->
                writer.write(word)
                writer.write("\t")
                writer.write(freq.toString())
                writer.write("\n")
            }
        }

        val followers = sortedMapOf<String, MutableList<String>>()
        URI(pairsUrl.get()).toURL().readText().lineSequence().forEach { line: String ->
            val parts = line.trim().trimStart('\uFEFF').split(' ')
            if (parts.size != 3 || parts[0] !in freqs || parts[1] !in freqs) return@forEach
            val count = (parts[2].toLongOrNull() ?: return@forEach) / 100_000
            if (count > 0) followers.getOrPut(parts[0]) { mutableListOf() }.add("${parts[1]} $count")
        }
        outputDir.get().file("word_pairs.tsv").asFile.bufferedWriter().use { writer ->
            followers.forEach { (word, next) -> writer.write("$word\t${next.joinToString(" ")}\n") }
        }
    }
}

val prepareDictionary = tasks.register<PrepareDictionary>("prepareDictionary") {
    sourceUrl.set("https://raw.githubusercontent.com/hermitdave/FrequencyWords/525f9b560de45753a5ea01069454e72e9aa541c6/content/2018/en/en_50k.txt")
    pairsUrl.set("https://raw.githubusercontent.com/wolfgarbe/SymSpell/736034a4f0436da6a98c94f83f54ec6de2ec25c6/SymSpell/frequency_bigramdictionary_en_243_342.txt")
    englishUrl.set("https://raw.githubusercontent.com/wolfgarbe/SymSpell/736034a4f0436da6a98c94f83f54ec6de2ec25c6/SymSpell/frequency_dictionary_en_82_765.txt")
    scrabbleUrl.set("https://raw.githubusercontent.com/dolph/dictionary/694bf9529e986f9175dcbf5fe5875d111941b708/enable1.txt")
    outputDir.set(layout.buildDirectory.dir("generated/dictionary"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(prepareDictionary, PrepareDictionary::outputDir)
    }
}

val keystoreFile: String? = System.getenv("KEYSTORE_FILE")

android {
    namespace = "com.moongooseorg.swipekeyboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.moongooseorg.swipekeyboard"
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.0.0-local"
    }

    signingConfigs {
        create("release") {
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (keystoreFile != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
