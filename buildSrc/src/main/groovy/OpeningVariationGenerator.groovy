import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
import groovy.json.JsonOutput
import groovy.json.JsonSlurper

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import org.gradle.api.GradleException
import java.util.zip.GZIPOutputStream

/** Precomputes legal opening position paths during the Gradle build, never on-device. */
class OpeningVariationGenerator {
    static void generate(File catalogFile, File outputDirectory) {
        if (!catalogFile.isFile()) {
            throw new GradleException("Opening catalog tidak ditemukan: ${catalogFile}")
        }
        def root
        new GZIPInputStream(new FileInputStream(catalogFile)).withCloseable { input ->
            root = new JsonSlurper().parse(input, 'UTF-8')
        }
        Map<String, List<Map>> byFamily = new TreeMap<>()
        Map<String, List<Map>> byPosition = new TreeMap<>()
        int validLines = 0
        int invalidLines = 0

        (root.entries as List).each { entry ->
            List<String> moves = (entry.uci ?: '').toString().trim().split(/\s+/).findAll { it }
            Board board = new Board()
            List<Map<String, String>> positions = []
            List<Map<String, Object>> lineIndexMatches = []
            boolean valid = true
            moves.each { String uci ->
                if (!valid) return
                String fen = board.getFen()
                String key = fen.trim().split(/\s+/).take(4).join(' ')
                boolean legal = board.legalMoves().any { it.toString().equalsIgnoreCase(uci) }
                if (!legal) {
                    valid = false
                    return
                }
                positions << [fenKey: key, nextMoveUci: uci.toLowerCase(Locale.ROOT)]
                lineIndexMatches << [positionKey: key, ply: positions.size() - 1, nextMoveUci: uci.toLowerCase(Locale.ROOT)]
                boolean applied = board.doMove(new Move(uci, board.getSideToMove()), true)
                if (!applied) valid = false
            }
            if (valid) {
                String finalFen = board.getFen()
                String finalKey = finalFen.trim().split(/\s+/).take(4).join(' ')
                positions << [fenKey: finalKey, nextMoveUci: '']
                lineIndexMatches << [positionKey: finalKey, ply: positions.size() - 1, nextMoveUci: '']
                lineIndexMatches.each { match ->
                    String positionShard = sha256(match.positionKey.toString()).substring(0, 2)
                    byPosition.computeIfAbsent(positionShard) { new TreeMap<String, List<Map>>() }
                        .computeIfAbsent(match.positionKey.toString()) { [] } << [entryId: entry.id.toString(), ply: match.ply, nextMoveUci: match.nextMoveUci]
                }
                String family = (entry.family ?: entry.name).toString()
                String shard = sha256(family).substring(0, 24)
                byFamily.computeIfAbsent(shard) { [] } << [id: entry.id.toString(), positions: positions]
                validLines++
            } else {
                invalidLines++
            }
        }

        if (validLines == 0) throw new GradleException('Generator tidak menghasilkan variasi opening yang valid')
        if (outputDirectory.exists()) outputDirectory.deleteDir()
        outputDirectory.mkdirs()
        byFamily.each { String shard, List<Map> lines ->
            File target = new File(outputDirectory, "${shard}.json.gz")
            new GZIPOutputStream(new FileOutputStream(target)).withCloseable { gzip ->
                gzip.write(JsonOutput.toJson(lines).getBytes(StandardCharsets.UTF_8))
            }
        }
        File positionIndexDirectory = new File(outputDirectory, 'position_index')
        positionIndexDirectory.mkdirs()
        int indexedPositions = 0
        byPosition.each { String shard, Map<String, List<Map>> positions ->
            positions.values().each { matches -> matches.sort { a, b -> (a.entryId <=> b.entryId) ?: (a.ply <=> b.ply) } }
            indexedPositions += positions.size()
            File target = new File(positionIndexDirectory, "${shard}.json.gz")
            new GZIPOutputStream(new FileOutputStream(target)).withCloseable { gzip ->
                gzip.write(JsonOutput.toJson(positions).getBytes(StandardCharsets.UTF_8))
            }
        }
        new File(outputDirectory, 'manifest.json').text = JsonOutput.prettyPrint(JsonOutput.toJson([
            formatVersion: 2,
            sourceCatalog: catalogFile.name,
            familyShards: byFamily.size(),
            positionIndexShards: byPosition.size(),
            indexedPositions: indexedPositions,
            validLines: validLines,
            invalidLines: invalidLines
        ]))
        println("Opening variations generated: ${validLines} lines, ${byFamily.size()} family shards, ${indexedPositions} indexed positions, ${invalidLines} invalid")
    }

    private static String sha256(String value) {
        MessageDigest.getInstance('SHA-256').digest(value.getBytes(StandardCharsets.UTF_8))
            .collect { String.format('%02x', it & 0xff) }.join()
    }
}
