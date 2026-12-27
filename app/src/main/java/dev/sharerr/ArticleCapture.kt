package dev.sharerr

import android.webkit.WebView
import org.json.JSONObject

// Explicit reader mode on an already displayed, supported article. Read only
// rendered article elements. Navigation, forms and other document data stay in
// the WebView. A blocked, clipped or ambiguous page remains in the web reader.
internal fun captureArticle(view:WebView,url:String,receive:(Feature?)->Unit) {
    if(view.url!=url || !isArticleLink(url)) {receive(null);return}
    view.postVisualStateCallback(1,object:WebView.VisualStateCallback() {
        override fun onComplete(requestId:Long) {
            if(view.url!=url || !view.isAttachedToWindow) receive(null)
            else readArticleFrame(view,url,receive)
        }
    })
}

private fun readArticleFrame(view:WebView,url:String,receive:(Feature?)->Unit) {
    val code="""
        (() => {
          if (location.href !== ${JSONObject.quote(url)} || document.readyState !== 'complete') return null;
          const visible = node => {
            const style=getComputedStyle(node);
            return node.getClientRects().length>0 && style.display!=='none' &&
                style.visibility==='visible' && Number(style.opacity)>0 && !node.hidden;
          };
          const gated='[aria-modal=true],dialog[open],input[type=password],.paywall,.login-mask,.follow-mask,[data-paywall]';
          if([...document.querySelectorAll(gated)].some(visible)) return null;
          if(/付费后阅读|购买后可|付费解锁|关注后可|关注后阅读|登录后可|需要登录|请完成验证|仅限会员|打开微博查看全文/.test(document.body.innerText)) return null;
          const root=document.querySelector('[itemprop="articleBody"],.WB_editor_iframe,.article-content,.article_content,article');
          if(!root || !visible(root) || !root.innerText.trim()) return null;
          for(let p=root; p && p!==document.body; p=p.parentElement) {
            const css=getComputedStyle(p);
            if(!visible(p) || (['hidden','clip'].includes(css.overflowY) && p.scrollHeight>p.clientHeight+2)) return null;
          }
          for(const e of document.body.querySelectorAll('*')) {
            if(e===root || e.contains(root) || !visible(e)) continue;
            const css=getComputedStyle(e);
            if(css.position==='fixed' && e.getBoundingClientRect().height>innerHeight*.28) return null;
          }
          const keep=['p','li','ol','ul','h1','h2','h3','h4','h5','h6','br','div','figcaption','blockquote','section','a'];
          const omit=['form','nav','button','input','textarea','script','style','footer','header','aside','iframe','video','audio','template','object','embed','svg'];
          const result=document.createElement('div');
          let budget=10000;
          function append(parent,node,depth) {
            if(--budget<0 || depth>48) { budget=-1; return; }
            if(node.nodeType===3) { parent.appendChild(document.createTextNode(node.nodeValue));return; }
            if(node.nodeType!==1 || !visible(node) || node.getAttribute('aria-hidden')==='true') return;
            const tag=node.localName;
            if(omit.includes(tag) || node.isContentEditable) return;
            const css=getComputedStyle(node);
            if(['hidden','clip'].includes(css.overflowY) && node.scrollHeight>node.clientHeight+2) return;
            if(tag==='img') {
              const src=node.currentSrc || node.src || '';
              if(src.startsWith('https://') && src.length<2048) {
                const img=document.createElement('img');
                img.setAttribute('data-src',src);
                img.alt=(node.alt || '').slice(0,150);
                parent.appendChild(img);
              }
              return;
            }
            const copy=document.createElement(keep.includes(tag)? tag:'span');
            if(tag==='a' && node.href && node.href.startsWith('https://')) copy.setAttribute('href',node.href);
            for(const child of node.childNodes) append(copy,child,depth+1);
            parent.appendChild(copy);
          }
          for(const child of root.childNodes) append(result,child,0);
          const body=result.innerHTML;
          if(budget<0 || !result.textContent.trim() || body.length>160000) return null;
          return {title:(document.title || '头条文章').slice(0,300),body};
        })()
    """.trimIndent()
    view.evaluateJavascript(code) { raw ->
        val page=if(view.url!=url) null else runCatching {
            val result=JSONObject(raw)
            val body=result.getString("body").takeIf {it.isNotBlank() && it.length<=160000} ?: return@runCatching null
            Feature("文章",result.value("title").take(300),"","",url,body)
        }.getOrNull()
        receive(page)
    }
}
