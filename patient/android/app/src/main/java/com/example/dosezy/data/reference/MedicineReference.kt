/*
 * Copyright (c) 2026 Saad <reach.saad@outlook.com> (@saad2134)
 * Licensed under the MIT License. See LICENSE in the project root for license information.
 */

package com.example.dosezy.data.reference

import com.example.dosezy.data.model.DosageUnit
import java.util.Locale

/**
 * One product from the bundled offline US medicine reference (openFDA NDC Directory, public domain).
 * Read-only reference data: never stored in Room, never synced, never sent anywhere.
 */
data class MedicineReferenceEntry(
    val name: String,
    val genericName: String,
    /** Strength of a single-ingredient product ("500 mg", "160 mg/5 mL"); blank for combinations. */
    val strength: String,
    /** "Acetaminophen 325 mg; Hydrocodone Bitartrate 5 mg" */
    val activeIngredients: String,
    val dosageForm: String,
    val route: String,
    val isPrescription: Boolean
) {
    /** Name written into the form: "Lisinopril 10 mg" or "Tylenol Extra Strength 500 mg"; combinations keep the product name only. */
    fun autofillName(): String =
        if (strength.isNotBlank() && !name.contains(strength, ignoreCase = true)) "$name $strength" else name

    /** Short reference line pre-filled into empty notes: "Acetaminophen 500 mg (Tablet, film coated)". */
    fun autofillNotes(): String = when {
        activeIngredients.isNotBlank() && dosageForm.isNotBlank() -> "$activeIngredients ($dosageForm)"
        activeIngredients.isNotBlank() -> activeIngredients
        else -> dosageForm
    }

    /** Subtitle for search results: generic name (when it differs), strength and form. */
    fun summaryLine(): String {
        val parts = mutableListOf<String>()
        if (genericName.isNotBlank() && !genericName.equals(name, ignoreCase = true)) parts += genericName
        if (strength.isNotBlank()) parts += strength
        else if (activeIngredients.isNotBlank() && parts.isEmpty()) parts += activeIngredients
        if (dosageForm.isNotBlank()) parts += dosageForm
        return parts.joinToString(" · ")
    }

    /**
     * Maps the FDA dosage form to the closest dose unit. Returns null when no unit fits safely
     * (injections, creams, patches, powders) so the user's current unit is left untouched.
     */
    fun suggestedDosageUnit(): DosageUnit? {
        val form = dosageForm.lowercase(Locale.ROOT)
        val routeLower = route.lowercase(Locale.ROOT)
        return when {
            form.contains("tablet") -> DosageUnit.TABLET
            form.contains("capsule") -> DosageUnit.CAPSULE
            form.contains("inhal") || form.contains("aerosol, metered") || form.contains("powder, metered") -> DosageUnit.PUFF
            form.contains("spray") -> DosageUnit.SPRAY
            form.contains("drop") -> DosageUnit.DROP
            (routeLower.contains("ophthalmic") || routeLower.contains("otic")) &&
                (form.contains("solution") || form.contains("suspension")) -> DosageUnit.DROP
            form.contains("injection") -> null
            routeLower.contains("oral") && LIQUID_FORMS.any { form.contains(it) } -> DosageUnit.ML
            else -> null
        }
    }

    private companion object {
        val LIQUID_FORMS = listOf("solution", "syrup", "suspension", "elixir", "liquid", "concentrate", "emulsion")
    }
}

/** Parses the bundled TSV (see patient/android/tools/medicine-db/build_us_medicines.py for the format). */
object MedicineReferenceParser {
    private const val COLUMN_COUNT = 7

    fun parse(lines: Sequence<String>): List<MedicineReferenceEntry> =
        lines.mapNotNull { parseLine(it) }.toList()

    fun parseLine(line: String): MedicineReferenceEntry? {
        if (line.isBlank() || line.startsWith("#")) return null
        val cols = line.split('\t')
        // Guard: Skip malformed rows instead of crashing the Add Medicine screen
        if (cols.size < COLUMN_COUNT || cols[0].isBlank()) return null
        return MedicineReferenceEntry(
            name = cols[0].trim(),
            genericName = cols[1].trim(),
            strength = cols[2].trim(),
            activeIngredients = cols[3].trim(),
            dosageForm = cols[4].trim(),
            route = cols[5].trim(),
            isPrescription = cols[6].trim() == "R"
        )
    }
}

/**
 * In-memory search over the reference list. Ranking: product name prefix, generic name prefix,
 * word-start match in name/generic/ingredients, then any substring match. Ties prefer shorter names.
 */
class MedicineReferenceIndex(entries: List<MedicineReferenceEntry>) {

    private class Indexed(
        val entry: MedicineReferenceEntry,
        val name: String,
        val generic: String,
        val haystack: String,
        val strengthValue: Double
    )

    private val indexed: List<Indexed> = entries.map {
        val name = normalize(it.name)
        val generic = normalize(it.genericName)
        Indexed(it, name, generic, "$name $generic ${normalize(it.activeIngredients)}", leadingNumber(it.strength))
    }

    val size: Int get() = indexed.size

    fun search(query: String, limit: Int = DEFAULT_LIMIT): List<MedicineReferenceEntry> {
        val q = normalize(query)
        if (q.length < MIN_QUERY_LENGTH) return emptyList()
        val wordStart = " $q"

        val scored = ArrayList<Pair<Int, Indexed>>()
        for (item in indexed) {
            val score = when {
                item.name.startsWith(q) -> 0
                item.generic.startsWith(q) -> 1
                (" " + item.haystack).contains(wordStart) -> 2
                item.haystack.contains(q) -> 3
                else -> continue
            }
            scored += score to item
        }

        // Guard: Collapse rows that would look identical in the list (same autofill name and form)
        val seen = HashSet<String>()
        return scored
            .sortedWith(compareBy<Pair<Int, Indexed>>(
                { it.first },
                { it.second.name.length },
                { it.second.name },
                // Guard: Numeric strength order (2.5 mg, 5 mg, 10 mg) instead of text order (10, 2.5, 20)
                { it.second.strengthValue },
                { it.second.entry.dosageForm }
            ))
            .asSequence()
            .map { it.second.entry }
            .filter { seen.add(normalize(it.autofillName()) + "|" + it.dosageForm.lowercase(Locale.ROOT)) }
            .take(limit)
            .toList()
    }

    companion object {
        const val MIN_QUERY_LENGTH = 2
        const val DEFAULT_LIMIT = 8

        private val LEADING_NUMBER = Regex("^\\d+(\\.\\d+)?")

        fun leadingNumber(strength: String): Double =
            LEADING_NUMBER.find(strength.trim())?.value?.toDoubleOrNull() ?: Double.MAX_VALUE

        fun normalize(text: String): String =
            text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9.%/]+"), " ").trim()
    }
}
