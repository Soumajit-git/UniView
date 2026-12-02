package com.example.uniview

import com.example.uniview.parser.CsvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class CsvParserTest {

    @Test
    fun parsesStandardCsvWithQuotesNewlinesAndBom() {
        val csv = "\uFEFFName,Role,Bio\r\n" +
            "\"Ada, Lovelace\",\"Mathematician\",\"Wrote \"\"first\"\" algorithm\non engine\"\r\n" +
            "Alan Turing,Computer Scientist\n"

        val result = CsvParser.parse(ByteArrayInputStream(csv.toByteArray(StandardCharsets.UTF_8)))

        assertEquals(3, result.columnCount)
        assertEquals(listOf("Name", "Role", "Bio"), result.headers)
        assertEquals(2, result.rows.size)
        assertEquals(
            listOf("Ada, Lovelace", "Mathematician", "Wrote \"first\" algorithm\non engine"),
            result.rows[0]
        )
        assertEquals(
            listOf("Alan Turing", "Computer Scientist", ""),
            result.rows[1]
        )
    }

    @Test
    fun parsesEmptyCsvGracefully() {
        val result = CsvParser.parse(ByteArrayInputStream(ByteArray(0)))
        assertEquals(0, result.columnCount)
        assertTrue(result.headers.isEmpty())
        assertTrue(result.rows.isEmpty())
    }
}
