package com.chesspilot.intelligence

import com.chesspilot.engine.EngineAnalysis
import com.chesspilot.engine.EngineCandidate
import com.chesspilot.engine.EngineScore
import org.junit.Assert.assertFalse
import org.junit.Test

class MaterialSacrificeValidatorTest {
    @Test fun quietOpeningMoveIsNotAutomaticallyBrilliant() {
        val before = EngineAnalysis(
            bestMoveUci = "e2e4", ponderMoveUci = null, depth = 16, score = "cp 0",
            principalVariationUci = listOf("e2e4", "e7e5"),
            candidates = listOf(EngineCandidate(1, "e2e4", 0, 16, EngineScore.Centipawn(0))),
            searchTimeMs = 1_500L, scoreDetail = EngineScore.Centipawn(0), searchComplete = true
        )
        val after = EngineAnalysis(
            bestMoveUci = "e7e5", ponderMoveUci = null, depth = 16, score = "cp 0",
            principalVariationUci = listOf("e7e5", "g1f3"),
            candidates = listOf(EngineCandidate(1, "e7e5", 0, 16, EngineScore.Centipawn(0))),
            searchTimeMs = 1_500L, scoreDetail = EngineScore.Centipawn(0), searchComplete = true
        )
        assertFalse(MaterialSacrificeValidator.isValidated(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            "e2e4", before, after
        ))
    }
}
