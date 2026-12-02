package com.example.uniview.parser

import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.RenderedDocument
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

object CsvParser {

    private const val MAX_ROWS = 50_000
    private const val MAX_COLUMNS = 500

    fun parse(inputStream: InputStream, delimiter: Char = ','): RenderedDocument.Csv {
        try {
            val allRows = mutableListOf<List<String>>()
            InputStreamReader(inputStream, StandardCharsets.UTF_8).use { reader ->
                val currentRow = mutableListOf<String>()
                val currentField = StringBuilder()
                var inQuotes = false
                var isFirstChar = true
                var chInt = reader.read()

                while (chInt != -1) {
                    val ch = chInt.toChar()
                    if (isFirstChar) {
                        isFirstChar = false
                        if (ch == '\uFEFF') {
                            chInt = reader.read()
                            continue
                        }
                    }

                    if (inQuotes) {
                        if (ch == '"') {
                            val nextInt = reader.read()
                            if (nextInt != -1 && nextInt.toChar() == '"') {
                                currentField.append('"')
                                chInt = reader.read()
                                continue
                            } else {
                                inQuotes = false
                                chInt = nextInt
                                continue
                            }
                        } else {
                            currentField.append(ch)
                        }
                    } else {
                        when (ch) {
                            '"' -> {
                                if (currentField.isEmpty()) {
                                    inQuotes = true
                                } else {
                                    currentField.append(ch)
                                }
                            }
                            delimiter -> {
                                if (currentRow.size < MAX_COLUMNS) {
                                    currentRow.add(currentField.toString())
                                }
                                currentField.setLength(0)
                            }
                            '\r' -> {
                                if (currentRow.size < MAX_COLUMNS) {
                                    currentRow.add(currentField.toString())
                                }
                                currentField.setLength(0)
                                allRows.add(currentRow.toList())
                                currentRow.clear()
                                if (allRows.size >= MAX_ROWS) break

                                val nextInt = reader.read()
                                if (nextInt != -1 && nextInt.toChar() == '\n') {
                                    chInt = reader.read()
                                    continue
                                } else {
                                    chInt = nextInt
                                    continue
                                }
                            }
                            '\n' -> {
                                if (currentRow.size < MAX_COLUMNS) {
                                    currentRow.add(currentField.toString())
                                }
                                currentField.setLength(0)
                                allRows.add(currentRow.toList())
                                currentRow.clear()
                                if (allRows.size >= MAX_ROWS) break
                            }
                            else -> currentField.append(ch)
                        }
                    }
                    chInt = reader.read()
                }

                if (allRows.size < MAX_ROWS && (currentField.isNotEmpty() || currentRow.isNotEmpty())) {
                    if (currentRow.size < MAX_COLUMNS) {
                        currentRow.add(currentField.toString())
                    }
                    allRows.add(currentRow.toList())
                }
            }

            if (allRows.isEmpty()) {
                return RenderedDocument.Csv(
                    headers = emptyList(),
                    rows = emptyList(),
                    columnCount = 0
                )
            }

            val columnCount = allRows.maxOf { it.size }.coerceAtLeast(1)
            val normalizedRows = allRows.map { row ->
                if (row.size == columnCount) {
                    row
                } else {
                    List(columnCount) { idx -> row.getOrElse(idx) { "" } }
                }
            }

            val headers = normalizedRows.first()
            val bodyRows = if (normalizedRows.size > 1) normalizedRows.drop(1) else emptyList()

            return RenderedDocument.Csv(
                headers = headers,
                rows = bodyRows,
                columnCount = columnCount
            )
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to read delimited text file: ${e.message}", e)
        }
    }
}
