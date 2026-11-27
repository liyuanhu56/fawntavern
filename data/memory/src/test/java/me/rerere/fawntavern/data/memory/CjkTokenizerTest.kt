package me.rerere.fawntavern.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CjkTokenizerTest {

    @Test
    fun `latin words are split whole`() {
        val terms = CjkTokenizer.terms("OpenAI embeddings are great")
        assertTrue("openai" in terms)
        assertTrue("embeddings" in terms)
        assertTrue("are" in terms)
    }

    @Test
    fun `cjk run yields unigrams and bigrams`() {
        val terms = CjkTokenizer.terms("记忆检索")
        assertTrue("记" in terms)
        assertTrue("忆" in terms)
        assertTrue("检索" in terms)
        assertTrue("记忆" in terms)
        assertTrue("忆检" in terms)
    }

    @Test
    fun `hyphenated and dotted tokens stay together`() {
        val terms = CjkTokenizer.terms("text-embedding-3 small.v2")
        assertTrue(terms.contains("text-embedding-3"))
        assertTrue(terms.contains("small.v2"))
    }

    @Test
    fun `punctuation is dropped`() {
        val terms = CjkTokenizer.terms("你好，世界！（hello）")
        assertTrue(terms.isNotEmpty())
        assertTrue(terms.none { it.contains("，") })
        assertTrue(terms.none { it.contains("！") })
    }

    @Test
    fun `blank text yields nothing`() {
        assertEquals(emptyList<String>(), CjkTokenizer.terms("   \n\t  "))
    }

    @Test
    fun `query terms are distinct with long tokens first`() {
        val terms = CjkTokenizer.queryTerms("的 记忆检索 memory")
        assertEquals(terms.size, terms.distinct().size)
        // 权重 1.0 的长 token 排在权重 0.3 的单字之前；同权重保持原出现顺序（稳定排序）
        val firstSingleChar = terms.indexOfFirst { it.length == 1 }
        assertTrue(firstSingleChar > 0)
        terms.drop(firstSingleChar).forEach { assertTrue(it.length == 1 || it == "memory") }
        assertTrue(terms.take(firstSingleChar).contains("记忆检索"))
        assertTrue("memory" in terms)
    }

    @Test
    fun `term weight favors long tokens`() {
        assertTrue(CjkTokenizer.termWeight("记忆") > CjkTokenizer.termWeight("的"))
    }
}
