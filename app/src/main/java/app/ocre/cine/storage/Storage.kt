package app.ocre.cine.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer

/** Onde os arquivos vão: pasta do app (interno), pasta escolhida pelo usuário (SAF: USB, cartão, interno). */
sealed class StorageTarget {
    abstract val label: String
    abstract val external: Boolean
    abstract fun mkdir(name: String): StorageTarget
    abstract fun create(name: String, mime: String): ParcelFileDescriptor
    abstract fun delete(name: String)
    abstract fun freeBytes(): Long

    class Local(val dir: File, override val label: String) : StorageTarget() {
        override val external = false
        override fun mkdir(name: String) = Local(File(dir, name).apply { mkdirs() }, label)
        override fun create(name: String, mime: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(File(dir, name), ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE)
        override fun delete(name: String) { File(dir, name).delete() }
        override fun freeBytes() = dir.usableSpace
    }

    class Saf(private val ctx: Context, val tree: Uri, val doc: Uri, override val label: String, override val external: Boolean) : StorageTarget() {
        private val cr get() = ctx.contentResolver
        override fun mkdir(name: String): StorageTarget {
            // reaproveita a pasta se já existir (senão o SAF cria "OCRE_LUTs (1)", "(2)"...)
            val u = findChild(name, DocumentsContract.Document.MIME_TYPE_DIR)
                ?: DocumentsContract.createDocument(cr, doc, DocumentsContract.Document.MIME_TYPE_DIR, name)
                ?: error("Não foi possível criar a pasta $name")
            return Saf(ctx, tree, u, label, external)
        }

        private fun findChild(name: String, mime: String? = null): Uri? {
            val child = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(doc))
            return runCatching {
                cr.query(child, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                    while (c.moveToNext()) if (c.getString(1) == name && (mime == null || c.getString(2) == mime))
                        return@use DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    null
                }
            }.getOrNull()
        }
        override fun create(name: String, mime: String): ParcelFileDescriptor {
            val u = DocumentsContract.createDocument(cr, doc, mime, name) ?: error("Não foi possível criar $name")
            return cr.openFileDescriptor(u, "w") ?: error("Sem acesso a $name")
        }
        override fun delete(name: String) {
            val child = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(doc))
            cr.query(child, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) if (c.getString(1) == name) {
                    DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)))
                }
            }
        }
        /**
         * Espaço livre do volume da pasta. Uma pasta SAF não abre como arquivo (o fstatvfs antigo sempre dava -1):
         * pergunta ao provedor pela raiz dele e, se não souber, ao sistema pelo caminho do volume. -1 = desconhecido.
         */
        override fun freeBytes(): Long {
            val rootId = DocumentsContract.getTreeDocumentId(tree).substringBefore(':')
            runCatching {
                cr.query(DocumentsContract.buildRootsUri(tree.authority ?: return@runCatching), arrayOf(
                    DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_AVAILABLE_BYTES), null, null, null)?.use { c ->
                    while (c.moveToNext()) if (c.getString(0) == rootId && !c.isNull(1)) return c.getLong(1)
                }
            }
            runCatching {
                val sm = ctx.getSystemService(StorageManager::class.java)
                val dir = sm.storageVolumes.firstOrNull { (it.uuid ?: "primary").equals(rootId, true) }?.directory
                if (dir != null) return android.os.StatFs(dir.path).availableBytes
            }
            return -1
        }
    }

    companion object {
        fun internalDefault(ctx: Context) = Local(
            File(ctx.getExternalFilesDir(null), "OCRE").apply { mkdirs() },
            "Interno (Android/data/app.ocre.cine)"
        )

        fun fromTree(ctx: Context, tree: Uri): Saf {
            val docId = DocumentsContract.getTreeDocumentId(tree)
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
            val volume = docId.substringBefore(':')
            val ext = volume != "primary"
            val sm = ctx.getSystemService(StorageManager::class.java)
            val name = sm.storageVolumes.firstOrNull { (it.uuid ?: "primary").equals(volume, true) }?.getDescription(ctx)
                ?: if (ext) "Armazenamento externo" else "Interno"
            return Saf(ctx, tree, doc, "$name/${docId.substringAfter(':')}", ext)
        }

        /** Arquivo de vídeo na galeria (Movies/OCRE) quando o destino é o interno padrão. */
        fun mediaStoreVideo(ctx: Context, name: String): Pair<Uri, ParcelFileDescriptor> {
            val v = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/OCRE")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)!!
            return uri to ctx.contentResolver.openFileDescriptor(uri, "w")!!
        }

        fun finishMediaStore(ctx: Context, uri: Uri) {
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }

        /** Volumes removíveis montados (USB-C / cartão). */
        fun removableVolumes(ctx: Context): List<String> {
            val sm = ctx.getSystemService(StorageManager::class.java)
            return sm.storageVolumes.filter { it.isRemovable && it.state == android.os.Environment.MEDIA_MOUNTED }.map { it.getDescription(ctx) }
        }
    }
}

/** Mede a velocidade real de escrita sustentada do destino (escreve e apaga um arquivo de teste). */
object StorageBenchmark {
    data class Result(val mbPerSec: Double, val freeBytes: Long)

    fun run(target: StorageTarget, totalMb: Int = 1024, onProgress: (Float) -> Unit = {}): Result {
        val name = "ocre_teste_velocidade.bin"
        val chunk = ByteBuffer.allocateDirect(16 shl 20)
        val rnd = java.util.Random(7); val arr = ByteArray(chunk.capacity()); rnd.nextBytes(arr); chunk.put(arr)
        val pfd = target.create(name, "application/octet-stream")
        val t0 = System.nanoTime()
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).channel.use { ch ->
                val n = totalMb / 16
                for (i in 0 until n) {
                    chunk.position(0)
                    while (chunk.hasRemaining()) ch.write(chunk)
                    onProgress((i + 1f) / n)
                }
                ch.force(true)
            }
        } finally {
            // falhou ou não, o arquivo de teste (até 1 GB) não pode ficar ocupando o disco
            runCatching { target.delete(name) }
        }
        val sec = (System.nanoTime() - t0) / 1e9
        return Result(totalMb / sec, target.freeBytes())
    }
}
