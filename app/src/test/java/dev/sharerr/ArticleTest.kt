package dev.sharerr

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ArticleTest {
    @Test fun richParagraphsKeepReadingOrderAndEveryImageHasAnIndex() {
        val cover="https://wx1.sinaimg.cn/cover.jpg"
        val a=articleContent("""
          <img src="$cover"/><h2>一、阅读</h2>
          <p>去 <a href="https://m.weibo.cn/status/123">正文</a> 看 <img alt="[doge]" src="//wx1.sinaimg.cn/emoji.png"/></p>
          <blockquote><p>被引用的段落</p></blockquote>
          <figure><img data-src="//wx1.sinaimg.cn/full.jpg" src="data:image/png;base64,X"><figcaption>图注</figcaption></figure>
          <p>最后一段</p>""",cover)
        assertEquals(listOf(0),a.headings)
        assertEquals(listOf(ParagraphType.HEADING,ParagraphType.BODY,ParagraphType.QUOTE,ParagraphType.IMAGE,
            ParagraphType.CAPTION,ParagraphType.BODY),a.parts.map {it.type})
        assertEquals(listOf(2),a.find("引用"))
        assertTrue(a.parts[1].html.contains("https://m.weibo.cn/status/123"))
        assertTrue(a.parts[1].html.contains("[doge]"))
        assertEquals(listOf(cover,"https://wx1.sinaimg.cn/full.jpg"),a.images)
        assertEquals(1,a.parts[3].image)
    }

    @Test fun ignoresHiddenFormsScriptsAndNonWeiboMedia() {
        val doc=articleContent("""<form>输入</form><style>样式</style><script>脚本</script>
            <iframe src="https://example.org">嵌入</iframe><div style="display: none">隐藏</div>
            <span hidden>不可见</span><img src="content://test/1"><img src="https://example.org/img.jpg">
            <p><a href="javascript:example()">仅文字</a></p>""")
        assertEquals("仅文字",doc.parts.single().html)
        assertTrue(doc.images.isEmpty())
    }

    @Test fun officialArticleScopeAndFeatureRoundTrip() {
        val url="https://weibo.com/ttarticle/p/show?from=feed&id=2309404021123980361744"
        assertTrue(isArticleLink(url))
        assertTrue(isArticleLink("https://card.weibo.com/article/m/show/id/1234"))
        for(s in listOf("http://weibo.com/ttarticle/p/show?id=1234",url.replace("weibo.com","weibo.com.example.org"),
            "https://weibo.com/ttarticle/p/show?id=abc","https://passport.weibo.com/signin","https://weibo.com/123/abc"))
            assertFalse(isArticleLink(s))
        val feature=JSONObject().put("page_title","阅读测试").put("page_url",url).put("content_html","<p>正文</p>").feature()!!
        assertEquals("文章",feature.kind)
        assertEquals(feature,feature.json().feature())
        assertEquals("问答",JSONObject().put("type","qa").put("title","问题").put("answer_content","回答").feature()?.kind)
    }
}
