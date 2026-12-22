package com.github.naofum.daisydownloader

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.github.naofum.daisydownloader.ui.DaisyDownloaderTheme
import com.github.naofum.daisydownloader.ui.MainScreen

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            viewModel.onShareIntent(intent)
        }
        setContent {
            DaisyDownloaderTheme {
                MainScreen(
                    viewModel = viewModel,
                    onOpenReader = ::openInReader,
                    onShareEpub = ::shareEpub,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.onShareIntent(intent)
    }

    /** androiddaisyreader がインストールされていれば直接開き、無ければリーダー選択を表示する。 */
    private fun openInReader(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, EpubStore.MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val direct = Intent(view).setPackage(READER_PACKAGE)
        try {
            startActivity(direct)
            return
        } catch (e: ActivityNotFoundException) {
            // インストールされていない場合は汎用のリーダー選択へ
        }
        try {
            startActivity(Intent.createChooser(view, getString(R.string.open_with_reader)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.error_no_reader, Toast.LENGTH_LONG).show()
        }
    }

    private fun shareEpub(uri: Uri, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = EpubStore.MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            clipData = ClipData.newUri(contentResolver, "EPUB", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share_epub)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.error_share_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val READER_PACKAGE = "com.github.naofum.androiddaisyreader"
    }
}
