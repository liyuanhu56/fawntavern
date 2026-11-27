package me.rerere.fawntavern.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LexicalScorerTest {

    private fun counts(vararg texts: String) =
        texts.map { CjkTokenizer.termCounts(it) }

    @Test
    fun `identical text outranks unrelated text`() {
        val query = CjkTokenizer.queryTerms("记忆检索")
        val docs = counts("记忆检索的实现在这里", "今天天气不错，适合出门散步")
        val scores = LexicalScorer.normalize(LexicalScorer.score(query, docs))
        assertTrue(scores[0] > scores[1])
        assertTrue(scores[1] == 0.0)
    }

    @Test
    fun `longer matching document scores higher through repeated terms`() {
        val query = CjkTokenizer.queryTerms("缓存命中")
        val docs = counts("缓存命中率", "缓存命中率很高，缓存命中意味着省钱，命中")
        val scores = LexicalScorer.normalize(LexicalScorer.score(query, docs))
        assertTrue(scores[1] > scores[0])
    }

    @Test
    fun `idf downweights ubiquitous terms`() {
        val docs = counts("聊天", "聊天", "聊天", "worldview")
        val query = CjkTokenizer.queryTerms("聊天")
        // "聊天" 在 3/4 文档出现，idf 低，但仍是唯一查询词 → 仍然相关
        val scores = LexicalScorer.score(query, docs)
        assertTrue(scores[0] > 0.0)
        assertTrue(scores[0] >= scores[2])
    }

    @Test
    fun `empty inputs are safe`() {
        assertEquals(0, LexicalScorer.score(emptyList(), emptyList()).size)
        val scores = LexicalScorer.score(CjkTokenizer.queryTerms("记忆"), counts("别的"))
        assertEquals(1, scores.size)
        assertEquals(0.0, scores[0], 1e-9)
    }

    @Test
    fun `normalize clamps into zero one`() {
        val raw = doubleArrayOf(0.0, 2.0, 4.0, 8.0)
        val out = LexicalScorer.normalize(raw)
        out.forEach {
            assertTrue(it >= 0.0 && it <= 1.0)
        }
        assertTrue(out[3] > out[2] && out[2] > out[1])
        assertEquals(0.0, out[0], 1e-9)
    }
}
