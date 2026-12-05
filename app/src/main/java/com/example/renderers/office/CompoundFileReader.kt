package com.example.renderers.office

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Bounded read-only MS-CFB (OLE2 Compound File Binary) container reader.
 * Supports reading streams from legacy .doc, .xls, and .ppt containers without external native libs.
 */
class CompoundFileReader private constructor(
    private val data: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val miniStreamCutoff: Int,
    private val fat: IntArray,
    private val miniFat: IntArray,
    private val miniStream: ByteArray,
    private val directoryEntries: Map<String, DirEntry>
) {
    data class DirEntry(
        val name: String,
        val objectType: Int,
        val startSector: Int,
        val streamSize: Long
    )

    fun hasStream(name: String): Boolean = directoryEntries.containsKey(name)

    fun streamNames(): Set<String> = directoryEntries.keys

    fun readStream(name: String, maxBytes: Long = MAX_STREAM_BYTES): ByteArray? {
        val entry = directoryEntries[name] ?: return null
        if (entry.streamSize <= 0L) return ByteArray(0)
        if (entry.streamSize > maxBytes) {
            throw IOException("OLE2 stream '$name' exceeds safety limit (${entry.streamSize} bytes)")
        }
        val expected = entry.streamSize.toInt()
        return if (expected < miniStreamCutoff && entry.objectType != ROOT_TYPE) {
            readChain(
                source = miniStream,
                fat = miniFat,
                startSector = entry.startSector,
                unitSize = miniSectorSize,
                headerOffset = 0,
                exactLength = expected
            )
        } else {
            readChain(
                source = data,
                fat = fat,
                startSector = entry.startSector,
                unitSize = sectorSize,
                headerOffset = sectorSize,
                exactLength = expected
            )
        }
    }

    companion object {
        private val OLE_SIGNATURE = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )
        private const val ROOT_TYPE = 5
        private const val STREAM_TYPE = 2
        private const val ENDOFCHAIN = -2
        private const val FREESECT = -1
        private const val MAX_FILE_BYTES = 32 * 1024 * 1024
        private const val MAX_STREAM_BYTES = 24L * 1024L * 1024L
        private const val MAX_SECTORS = 200_000

        fun open(bytes: ByteArray): CompoundFileReader {
            if (bytes.size < 512) throw IOException("File is smaller than OLE2 header.")
            if (bytes.size > MAX_FILE_BYTES) throw IOException("OLE2 document exceeds 32 MiB size limit.")
            for (i in OLE_SIGNATURE.indices) {
                if (bytes[i] != OLE_SIGNATURE[i]) {
                    throw IOException("Not a valid OLE2 Compound File.")
                }
            }

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val sectorShift = bb.getShort(30).toInt() and 0xFFFF
            val miniShift = bb.getShort(32).toInt() and 0xFFFF
            if (sectorShift !in 9..12) throw IOException("Unsupported CFB sector shift: $sectorShift")
            if (miniShift !in 4..sectorShift) throw IOException("Unsupported CFB mini-sector shift: $miniShift")

            val sectorSize = 1 shl sectorShift
            val miniSectorSize = 1 shl miniShift
            val totalFatSectors = bb.getInt(44)
            val firstDirSector = bb.getInt(48)
            val miniCutoff = bb.getInt(56)
            val firstMiniFatSector = bb.getInt(60)
            val numMiniFatSectors = bb.getInt(64)
            val firstDifatSector = bb.getInt(68)
            val numDifatSectors = bb.getInt(72)

            if (totalFatSectors <= 0 || totalFatSectors > MAX_SECTORS) {
                throw IOException("Invalid CFB FAT sector count: $totalFatSectors")
            }

            // Collect FAT sector indices from header (up to 109) + DIFAT chain
            val fatSectorIds = ArrayList<Int>(min(totalFatSectors, 4096))
            for (idx in 0 until 109) {
                val sec = bb.getInt(76 + idx * 4)
                if (sec >= 0 && fatSectorIds.size < totalFatSectors) {
                    fatSectorIds.add(sec)
                }
            }

            var difatSec = firstDifatSector
            var difatSteps = 0
            val intsPerSector = sectorSize / 4
            while (difatSec >= 0 && difatSteps < numDifatSectors && difatSteps < 1024 && fatSectorIds.size < totalFatSectors) {
                val off = (difatSec + 1) * sectorSize
                if (off < 0 || off + sectorSize > bytes.size) break
                for (k in 0 until intsPerSector - 1) {
                    val sec = bb.getInt(off + k * 4)
                    if (sec >= 0 && fatSectorIds.size < totalFatSectors) {
                        fatSectorIds.add(sec)
                    }
                }
                difatSec = bb.getInt(off + (intsPerSector - 1) * 4)
                difatSteps++
            }

            val fat = IntArray(fatSectorIds.size * intsPerSector)
            for (sIdx in fatSectorIds.indices) {
                val off = (fatSectorIds[sIdx] + 1) * sectorSize
                if (off < 0 || off + sectorSize > bytes.size) {
                    throw IOException("Corrupt CFB FAT sector offset")
                }
                for (k in 0 until intsPerSector) {
                    fat[sIdx * intsPerSector + k] = bb.getInt(off + k * 4)
                }
            }

            val dirBytes = readChain(
                source = bytes,
                fat = fat,
                startSector = firstDirSector,
                unitSize = sectorSize,
                headerOffset = sectorSize,
                exactLength = -1
            )

            val entries = linkedMapOf<String, DirEntry>()
            var rootEntry: DirEntry? = null
            val dirCount = dirBytes.size / 128
            for (idx in 0 until dirCount) {
                val base = idx * 128
                val objType = dirBytes[base + 66].toInt() and 0xFF
                if (objType == 0) continue
                val nameLenBytes = ((dirBytes[base + 64].toInt() and 0xFF) or ((dirBytes[base + 65].toInt() and 0xFF) shl 8))
                val clampedNameLen = (nameLenBytes - 2).coerceIn(0, 62)
                val name = String(dirBytes, base, clampedNameLen, Charsets.UTF_16LE)
                val startSec = ByteBuffer.wrap(dirBytes, base + 116, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val sizeLow = ByteBuffer.wrap(dirBytes, base + 120, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
                val entry = DirEntry(name, objType, startSec, sizeLow)
                if (objType == ROOT_TYPE) {
                    rootEntry = entry
                } else if (objType == STREAM_TYPE && name.isNotEmpty() && !entries.containsKey(name)) {
                    entries[name] = entry
                }
            }

            val miniFatList = ArrayList<Int>()
            if (firstMiniFatSector >= 0 && numMiniFatSectors > 0) {
                val miniFatBytes = readChain(
                    source = bytes,
                    fat = fat,
                    startSector = firstMiniFatSector,
                    unitSize = sectorSize,
                    headerOffset = sectorSize,
                    exactLength = numMiniFatSectors * sectorSize
                )
                val mbb = ByteBuffer.wrap(miniFatBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (k in 0 until miniFatBytes.size / 4) {
                    miniFatList.add(mbb.getInt(k * 4))
                }
            }
            val miniFat = miniFatList.toIntArray()

            val miniStream = if (rootEntry != null && rootEntry.startSector >= 0 && rootEntry.streamSize > 0L) {
                readChain(
                    source = bytes,
                    fat = fat,
                    startSector = rootEntry.startSector,
                    unitSize = sectorSize,
                    headerOffset = sectorSize,
                    exactLength = rootEntry.streamSize.coerceAtMost(MAX_STREAM_BYTES).toInt()
                )
            } else {
                ByteArray(0)
            }

            return CompoundFileReader(
                data = bytes,
                sectorSize = sectorSize,
                miniSectorSize = miniSectorSize,
                miniStreamCutoff = miniCutoff.coerceAtLeast(512),
                fat = fat,
                miniFat = miniFat,
                miniStream = miniStream,
                directoryEntries = entries
            )
        }

        private fun readChain(
            source: ByteArray,
            fat: IntArray,
            startSector: Int,
            unitSize: Int,
            headerOffset: Int,
            exactLength: Int
        ): ByteArray {
            if (startSector < 0 || startSector == ENDOFCHAIN || startSector == FREESECT) {
                return ByteArray(0)
            }
            val maxUnits = min(MAX_SECTORS, if (exactLength > 0) (exactLength + unitSize - 1) / unitSize + 2 else MAX_SECTORS)
            val visited = HashSet<Int>(min(maxUnits, 1024))
            val out = ArrayList<ByteArray>()
            var cur = startSector
            var steps = 0
            while (cur >= 0 && cur < fat.size && steps < maxUnits) {
                if (!visited.add(cur)) {
                    throw IOException("Cycle detected in OLE2 sector chain")
                }
                val offset = headerOffset + cur * unitSize
                if (offset < 0 || offset >= source.size) break
                val avail = min(unitSize, source.size - offset)
                out.add(source.copyOfRange(offset, offset + avail))
                cur = fat[cur]
                steps++
                if (cur == ENDOFCHAIN || cur == FREESECT) break
            }
            val total = out.sumOf { it.size }
            val finalLen = if (exactLength in 0 until total) exactLength else total
            val result = ByteArray(finalLen)
            var pos = 0
            for (chunk in out) {
                if (pos >= finalLen) break
                val take = min(chunk.size, finalLen - pos)
                System.arraycopy(chunk, 0, result, pos, take)
                pos += take
            }
            return result
        }
    }
}
