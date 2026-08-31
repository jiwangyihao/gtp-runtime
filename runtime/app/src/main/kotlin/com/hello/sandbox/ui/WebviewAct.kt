package com.hello.sandbox.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.*
import com.hello.sandbox.ui.base.BaseAct
import top.niunaijun.blackboxa.databinding.ActivityWebviewBinding

class WebviewAct : BaseAct() {
  private lateinit var binding: ActivityWebviewBinding
  private var url: String? = null

  companion object {
    const val paramUrl = "url"
    const val paramTitle = "title"
    fun start(context: Context, url: String, title: String?) {
      val intent = Intent(context, WebviewAct::class.java)
      intent.putExtra(paramUrl, url)
      intent.putExtra(paramTitle, title)
      context.startActivity(intent)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    binding = ActivityWebviewBinding.inflate(layoutInflater)
    setContentView(binding.root)
    binding.vnNavigationbar.setLeftIconOnClick { finish() }
    url = intent.getStringExtra(paramUrl)
    title = intent.getStringExtra(paramTitle)
    binding.vnNavigationbar.setTitle(title)
    initWebview()
  }

  private fun initWebview() {
    val client: WebViewClient =
      object : WebViewClient() {
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
          return true
        }

        override fun onReceivedError(
          view: WebView?,
          request: WebResourceRequest?,
          error: WebResourceError?
        ) {
          super.onReceivedError(view, request, error)
          binding.webview.visibility = View.GONE
          binding.errorWeb.visibility = View.VISIBLE
        }
      }
    binding.webview.webChromeClient = WebChromeClient()
    binding.webview.webViewClient = client
    val settings: WebSettings = binding.webview.settings
    settings.javaScriptEnabled = false
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.domStorageEnabled = false
    settings.loadsImagesAutomatically = true
    settings.blockNetworkImage = true
    settings.blockNetworkLoads = true
    settings.loadWithOverviewMode = false
    settings.allowFileAccess = true
    settings.useWideViewPort = true
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    binding.webview.isHorizontalScrollBarEnabled = false
    binding.webview.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    url?.let { binding.webview.loadUrl(it) }
  }
}
