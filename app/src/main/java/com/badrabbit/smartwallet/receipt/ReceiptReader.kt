package com.badrabbit.smartwallet.receipt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Читает текст с квитанции, которой поделились с приложением: PDF (первая страница) или картинка.
 * Распознавание идёт на телефоне, библиотекой Tesseract с языковыми файлами из самого приложения;
 * в сеть ничего не уходит — у приложения нет сетевых разрешений. Файл квитанции не сохраняется.
 */
class ReceiptReader(private val context: Context) {
    private val mutex = Mutex()

    /**
     * Текст из PDF, в котором он есть как текст (так устроена банковская выписка), строками
     * в том порядке, как они идут на странице. Пустая строка — в PDF только картинка
     * (так устроена квитанция), null — это не PDF или его не удалось открыть.
     */
    suspend fun pdfText(uri: Uri): String? = withContext(Dispatchers.Default) {
        mutex.withLock {
            runCatching {
                if (!isPdf(uri)) return@runCatching null
                context.contentResolver.openInputStream(uri)?.use { extractPdfText(context, it) }
            }.getOrNull()
        }
    }

    /** Распознанный текст либо null, если файл не удалось открыть или прочитать. */
    suspend fun read(uri: Uri): String? = withContext(Dispatchers.Default) {
        mutex.withLock {
            runCatching {
                val bitmap = load(uri) ?: return@runCatching null
                try { recognize(bitmap) } finally { bitmap.recycle() }
            }.getOrNull()
        }
    }

    private fun load(uri: Uri): Bitmap? {
        context.contentResolver.openInputStream(uri)?.close() ?: return null
        return if (isPdf(uri)) renderPdf(uri) else decodeImage(uri)
    }

    private fun isPdf(uri: Uri): Boolean {
        val resolver = context.contentResolver
        if (resolver.getType(uri) == "application/pdf") return true
        val head = ByteArray(5)
        resolver.openInputStream(uri)?.use { it.read(head) } ?: return false
        return String(head, Charsets.US_ASCII) == "%PDF-"
    }

    /** PdfRenderer нужен файл с произвольным доступом, поэтому PDF на время копируется в кэш. */
    private fun renderPdf(uri: Uri): Bitmap? {
        val copy = File.createTempFile("receipt", ".pdf", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { src -> copy.outputStream().use { dst -> if (copyLimited(src, dst) == null) return null } }
            ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pdf ->
                    if (pdf.pageCount == 0) return null
                    pdf.openPage(0).use { page ->
                        val scale = TARGET_WIDTH.toFloat() / page.width
                        val bitmap = Bitmap.createBitmap(TARGET_WIDTH, (page.height * scale).toInt().coerceIn(1, MAX_SIDE), Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE) // у страницы PDF прозрачный фон
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        return bitmap
                    }
                }
            }
        } finally {
            copy.delete()
        }
    }

    private fun decodeImage(uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun recognize(bitmap: Bitmap): String? {
        val api = TessBaseAPI()
        try {
            if (!api.init(dataDir().absolutePath, LANGUAGES)) return null
            // Квитанция — разрозненные строки «подпись … значение», а не сплошной текст.
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
            api.setImage(bitmap)
            return api.utF8Text
        } finally {
            api.recycle()
        }
    }

    /** Tesseract читает языковые файлы только с диска: при первом запуске копируем их из приложения. */
    private fun dataDir(): File {
        val root = File(context.noBackupFilesDir, "ocr")
        val dir = File(root, "tessdata").apply { mkdirs() }
        for (lang in LANGUAGES.split('+')) {
            val name = "$lang.traineddata"
            val target = File(dir, name)
            val size = context.assets.openFd("tessdata/$name").use { it.length }
            if (target.length() != size) {
                context.assets.open("tessdata/$name").use { src -> target.outputStream().use { src.copyTo(it) } }
            }
        }
        return root
    }

    private fun copyLimited(src: java.io.InputStream, dst: java.io.OutputStream): Long? {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = src.read(buffer)
            if (n < 0) return total
            total += n
            if (total > MAX_FILE_BYTES) return null
            dst.write(buffer, 0, n)
        }
    }

    companion object {
        /** Текст PDF построчно, как на странице. Вынесено отдельно, чтобы проверять тестом на настоящем файле. */
        fun extractPdfText(context: Context, input: java.io.InputStream): String? {
            PDFBoxResourceLoader.init(context.applicationContext)
            return PDDocument.load(input).use { doc ->
                if (doc.numberOfPages > MAX_PAGES) null else PDFTextStripper().apply { sortByPosition = true }.getText(doc)
            }
        }

        private const val LANGUAGES = "rus+eng"
        private const val TARGET_WIDTH = 1240 // A4 при 150 точках на дюйм: на таком размере проверено распознавание
        private const val MAX_SIDE = 4096
        private const val MAX_PAGES = 200
        private const val MAX_FILE_BYTES = 20L * 1024 * 1024
    }
}
