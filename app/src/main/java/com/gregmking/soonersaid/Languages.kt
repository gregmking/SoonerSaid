package com.gregmking.soonersaid

import java.util.Locale

/** The languages ElevenLabs transcribes, by their names on this phone. */
object Languages {
    /** As the service lists them, in three letters. */
    private val known = """
        afr amh ara asm ast aze bak bas bel ben bhr bod bos bre bul cat ceb ces chv ckb cnh cre cym dan dav deu div dyu
        ell eng epo est eus fao fas fil fin fra fry ful gla gle glg guj hat hau heb hin hrv hsb hun hye ibo ina ind isl
        ita jav jpn kab kan kas kat kaz kea khm kin kir kln kmr kor kur lao lat lav lij lin lit ltg ltz lug luo mal mar
        mdf mhr mkd mlg mlt mon mri mrj msa mya myv nan nb nep nhi nld nn nno nob nor nso nya oci ori orm oss pan pol
        por pus quy roh ron rus sah san sat sin skr slk slv smo sna snd som sot spa sqi srd srp sun swa swe tam tat tel
        tgk tgl tha tig tir tl tok ton tsn tuk tur twi uig ukr umb urd uzb vie vot vro wol xho yid yor yue zgh zho zul
        zza
    """.split(Regex("\\s+")).toSet()

    /** The two-letter code of a language the service knows, or empty, which has it work out the language. */
    fun code(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        val three = runCatching { locale.isO3Language }.getOrDefault("")
        return if (three.isNotEmpty() && three in known) locale.language else ""
    }

    /** The languages this phone is set to, as far as the service knows them. */
    fun ofPhone(phone: List<Locale>): List<String> = phone.map { code(it.toLanguageTag()) }.filter(String::isNotEmpty).distinct()

    /** "English and Spanish": what is expected until the user chooses. */
    fun names(codes: List<String>): String =
        if (codes.size > 1) codes.dropLast(1).joinToString(transform = ::name) + " and " + name(codes.last()) else name(codes.firstOrNull().orEmpty())

    fun name(code: String): String = if (code.isEmpty()) "Any language" else
        Locale.forLanguageTag(code).run { getDisplayLanguage(Locale.getDefault()).replaceFirstChar { it.titlecase() } }

    /** Any language, then the phone's own, then the rest by name. */
    fun choices(phone: List<Locale>): List<String> {
        val own = ofPhone(phone)
        val rest = Locale.getISOLanguages().filter { code(it) == it && name(it).lowercase() != it }.sortedBy(::name)
        return (listOf("") + own + rest).distinct()
    }
}
