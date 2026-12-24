package com.siam.dmiatrl.telemetry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream

/**
 * Streaming read-only importer for PerpRadarScanner ML Harvest `.csv` files and `.zip` archives.
 *
 * Inside ZIP archives:
 * - Streams **only** entries whose filename matches `bars_*.csv` (any directory depth).
 * - Safely skips sidecars (`harvest_meta.jsonl`, `schema_v*.json`, etc.) and reports them.
 * - Never loads the entire file or archive into RAM.
 */
class TelemetryImportService(
    private val store: SqliteTelemetryStore
) {
    companion object {
        private val BARS_CSV_REGEX = Regex("^bars_.*\\.csv$", RegexOption.IGNORE_CASE)

        fun isSupportedZipEntry(entryPath: String): Boolean {
            val fileName = entryPath.substringAfterLast('/').substringAfterLast('\\')
            return BARS_CSV_REGEX.matches(fileName)
        }
    }

    suspend fun importStream(
        inputStream: InputStream,
        sourceName: String,
        onProgress: (TelemetryImportProgress) -> Unit = {}
    ): TelemetryImportSummary = withContext(Dispatchers.IO) {
        val isZip = sourceName.lowercase().endsWith(".zip")
        val importedEntries = ArrayList<String>()
        val skippedEntries = ArrayList<String>()
        val errorSamples = ArrayList<String>()
        val schemas = LinkedHashSet<Int>()
        var totalAccepted = 0
        var totalDuplicates = 0
        var totalRejected = 0
        var headerFailures = 0

        if (!isZip) {
            onProgress(TelemetryImportProgress(isImporting = true, currentEntry = sourceName))
            val reader = InputStreamReader(BufferedInputStream(inputStream, 32 * 1024), Charsets.UTF_8)
            val stats = MlHarvestCsvParser.parseStream(
                reader = reader,
                sourceName = sourceName,
                sourceEntry = null,
                onHeaderInvalid = { headerFailures++ },
                onBatch = { batch ->
                    val (ins, dup) = runBlocking { store.insertBatch(batch) }
                    totalAccepted += ins
                    totalDuplicates += dup
                },
                onProgress = { proc, _, rej ->
                    onProgress(
                        TelemetryImportProgress(
                            isImporting = true,
                            currentEntry = sourceName,
                            processedRows = proc,
                            acceptedRows = totalAccepted,
                            duplicateRows = totalDuplicates,
                            rejectedRows = rej
                        )
                    )
                }
            )
            totalRejected += stats.rejected
            schemas.addAll(stats.schemaVersions)
            errorSamples.addAll(stats.errorSamples)
            if (headerFailures == 0) importedEntries.add(sourceName) else skippedEntries.add(sourceName)
        } else {
            ZipInputStream(BufferedInputStream(inputStream, 32 * 1024)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        entry = zis.nextEntry
                        continue
                    }
                    if (!isSupportedZipEntry(name)) {
                        skippedEntries.add(name)
                        zis.closeEntry()
                        entry = zis.nextEntry
                        continue
                    }
                    onProgress(
                        TelemetryImportProgress(
                            isImporting = true,
                            currentEntry = name,
                            acceptedRows = totalAccepted,
                            duplicateRows = totalDuplicates,
                            rejectedRows = totalRejected
                        )
                    )
                    var entryHeaderFailed = false
                    val entryReader = InputStreamReader(NonClosingInputStream(zis), Charsets.UTF_8)
                    val stats = MlHarvestCsvParser.parseStream(
                        reader = entryReader,
                        sourceName = sourceName,
                        sourceEntry = name,
                        onHeaderInvalid = {
                            entryHeaderFailed = true
                            headerFailures++
                        },
                        onBatch = { batch ->
                            val (ins, dup) = runBlocking { store.insertBatch(batch) }
                            totalAccepted += ins
                            totalDuplicates += dup
                        },
                        onProgress = { proc, _, rej ->
                            onProgress(
                                TelemetryImportProgress(
                                    isImporting = true,
                                    currentEntry = name,
                                    processedRows = proc,
                                    acceptedRows = totalAccepted,
                                    duplicateRows = totalDuplicates,
                                    rejectedRows = totalRejected + rej
                                )
                            )
                        }
                    )
                    totalRejected += stats.rejected
                    schemas.addAll(stats.schemaVersions)
                    if (errorSamples.size < 10) {
                        for (err in stats.errorSamples) {
                            if (errorSamples.size < 10) errorSamples.add("[$name] $err")
                        }
                    }
                    if (!entryHeaderFailed) importedEntries.add(name) else skippedEntries.add(name)
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        val isPartial = (totalRejected > 0 || headerFailures > 0) && totalAccepted > 0
        onProgress(
            TelemetryImportProgress(
                isImporting = false,
                currentEntry = "",
                processedRows = totalAccepted + totalDuplicates + totalRejected,
                acceptedRows = totalAccepted,
                duplicateRows = totalDuplicates,
                rejectedRows = totalRejected
            )
        )
        TelemetryImportSummary(
            sourceName = sourceName,
            importedEntries = importedEntries,
            skippedEntries = skippedEntries,
            acceptedRows = totalAccepted,
            duplicateRows = totalDuplicates,
            rejectedRows = totalRejected,
            schemaVersionsSeen = schemas,
            errorSamples = errorSamples,
            isPartial = isPartial
        )
    }

    /** Prevents `InputStreamReader` from closing the outer `ZipInputStream` between entries. */
    private class NonClosingInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() {
            // intentionally do not close delegate
        }
    }
}
