/*
 * Copyright (c) 2026 Saad <reach.saad@outlook.com> (@saad2134)
 * Licensed under the MIT License. See LICENSE in the project root for license information.
 */

package com.example.dosezy

import com.example.dosezy.data.model.DosageUnit
import com.example.dosezy.data.reference.MedicineReferenceEntry
import com.example.dosezy.data.reference.MedicineReferenceIndex
import com.example.dosezy.data.reference.MedicineReferenceParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicineReferenceTest {

    private val sampleTsv = """
        # Dosezy offline US medicine reference. Source: openFDA NDC Directory
        # name	generic	strength	active_ingredients	dosage_form	route	R=prescription,O=OTC
        Lisinopril	Lisinopril	10 mg	Lisinopril 10 mg	Tablet	Oral	R
        Lisinopril	Lisinopril	20 mg	Lisinopril 20 mg	Tablet	Oral	R
        Zestril	Lisinopril	10 mg	Lisinopril 10 mg	Tablet	Oral	R
        Tylenol Extra Strength	Acetaminophen	500 mg	Acetaminophen 500 mg	Tablet, film coated	Oral	O
        Children's Tylenol	Acetaminophen	160 mg/5 mL	Acetaminophen 160 mg/5 mL	Suspension	Oral	O
        Norco	Hydrocodone Bitartrate and Acetaminophen		Acetaminophen 325 mg; Hydrocodone Bitartrate 5 mg	Tablet	Oral	R
        Albuterol	Albuterol Sulfate	90 ug/1	Albuterol Sulfate 90 ug/1	Aerosol, metered	Respiratory (inhalation)	R
        Insulin Glargine	Insulin Glargine	100 USP units/mL	Insulin Glargine 100 USP units/mL	Injection, solution	Subcutaneous	R
        malformed row without enough columns
    """.trimIndent()

    private val entries = MedicineReferenceParser.parse(sampleTsv.lineSequence())
    private val index = MedicineReferenceIndex(entries)

    @Test
    fun parser_skipsCommentsAndMalformedRows() {
        assertEquals(8, entries.size)
        val norco = entries.first { it.name == "Norco" }
        assertEquals("", norco.strength)
        assertEquals("Acetaminophen 325 mg; Hydrocodone Bitartrate 5 mg", norco.activeIngredients)
        assertTrue(norco.isPrescription)
        assertTrue(!entries.first { it.name == "Tylenol Extra Strength" }.isPrescription)
    }

    @Test
    fun search_ranksProductNamePrefixFirst_thenGeneric() {
        val results = index.search("lisin")
        assertEquals("Lisinopril 10 mg", results.first().autofillName())
        // Zestril matches only through its generic name, so it ranks after the Lisinopril products
        assertTrue(results.indexOfFirst { it.name == "Zestril" } > results.indexOfFirst { it.name == "Lisinopril" })
    }

    @Test
    fun search_findsBrandByGenericAndIngredientWords() {
        val names = index.search("acetaminophen").map { it.name }
        assertTrue("Tylenol Extra Strength" in names)
        assertTrue("Norco" in names)
        val hydro = index.search("hydrocodone").map { it.name }
        assertEquals(listOf("Norco"), hydro)
    }

    @Test
    fun search_ignoresCaseAndPunctuation_andRequiresTwoCharacters() {
        assertEquals("Children's Tylenol", index.search("CHILDREN'S")[0].name)
        assertTrue(index.search("t").isEmpty())
        assertTrue(index.search("   ").isEmpty())
        assertTrue(index.search("zzzz-not-a-drug").isEmpty())
    }

    @Test
    fun search_respectsLimit() {
        assertEquals(2, index.search("li", limit = 2).size)
    }

    @Test
    fun search_ordersStrengthsNumerically() {
        val strengths = listOf("20 mg", "2.5 mg", "10 mg", "5 mg").map {
            MedicineReferenceEntry("Lisinopril", "Lisinopril", it, "Lisinopril $it", "Tablet", "Oral", true)
        }
        val results = MedicineReferenceIndex(strengths).search("lisinopril")
        assertEquals(listOf("2.5 mg", "5 mg", "10 mg", "20 mg"), results.map { it.strength })
    }

    @Test
    fun autofillName_addsStrengthOnlyForSingleIngredientProducts() {
        assertEquals("Tylenol Extra Strength 500 mg", entries.first { it.name == "Tylenol Extra Strength" }.autofillName())
        assertEquals("Norco", entries.first { it.name == "Norco" }.autofillName())
        val alreadyNamed = MedicineReferenceEntry("Aspirin 81 mg", "Aspirin", "81 mg", "Aspirin 81 mg", "Tablet", "Oral", false)
        assertEquals("Aspirin 81 mg", alreadyNamed.autofillName())
    }

    @Test
    fun autofillNotes_combinesIngredientsAndForm() {
        assertEquals(
            "Acetaminophen 500 mg (Tablet, film coated)",
            entries.first { it.name == "Tylenol Extra Strength" }.autofillNotes()
        )
    }

    @Test
    fun suggestedDosageUnit_mapsFormsAndLeavesUnsafeOnesAlone() {
        assertEquals(DosageUnit.TABLET, entries.first { it.name == "Lisinopril" }.suggestedDosageUnit())
        assertEquals(DosageUnit.ML, entries.first { it.name == "Children's Tylenol" }.suggestedDosageUnit())
        assertEquals(DosageUnit.PUFF, entries.first { it.name == "Albuterol" }.suggestedDosageUnit())
        // Guard: Injections (e.g. insulin dosed in units) must not be forced into a wrong unit
        assertNull(entries.first { it.name == "Insulin Glargine" }.suggestedDosageUnit())
        val eyeDrops = MedicineReferenceEntry("Timolol", "Timolol Maleate", "5 mg/mL", "Timolol Maleate 5 mg/mL", "Solution", "Ophthalmic", true)
        assertEquals(DosageUnit.DROP, eyeDrops.suggestedDosageUnit())
        val capsule = MedicineReferenceEntry("Amoxicillin", "Amoxicillin", "500 mg", "Amoxicillin 500 mg", "Capsule", "Oral", true)
        assertEquals(DosageUnit.CAPSULE, capsule.suggestedDosageUnit())
    }

    @Test
    fun summaryLine_showsGenericWhenDifferent() {
        assertEquals("Lisinopril · 10 mg · Tablet", entries.first { it.name == "Zestril" }.summaryLine())
        assertEquals("10 mg · Tablet", entries.first { it.name == "Lisinopril" }.summaryLine())
    }
}
