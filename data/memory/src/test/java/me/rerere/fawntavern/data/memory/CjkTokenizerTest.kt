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
    fun `query terms are distinct with single chars trailing`() {
        val terms = CjkTokenizer.queryTerms("的 记忆检索 memory")
        assertEquals(terms.size, terms.distinct().size)
        assertEquals("的", terms.last())
        assertTrue("记忆" in terms)
        assertTrue("memory" in terms)
    }

    @Test
    fun `term weight favors long tokens`() {
        assertTrue(CjkTokenizer.termWeight("记忆") > CjkTokenizer.termWeight("的"))
    }
}
