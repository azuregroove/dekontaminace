package cz.radek.dekontaminace.net

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

/**
 * Databáze vlastníků sítí je v APK (asset asn.bin, v APK zkomprimovaná na asi 5,6 MB). Při prvním použití
 * a po každé aktualizaci aplikace se rozbalí do souborů aplikace (asi 11,5 MB) a čte se
 * přes mapování do paměti, takže v RAM nesedí celá. Volat mimo hlavní vlákno.
 */
object AsnStore {

    private const val ASSET = "asn.bin.gz"
    private const val FILE = "asn.bin"
    private const val STAMP = "asn.verze"

    @Volatile
    private var db: AsnDb? = null

    @Synchronized
    fun get(context: Context): AsnDb? {
        db?.let { return it }
        return runCatching {
            val dir = context.filesDir
            val file = File(dir, FILE)
            val stamp = File(dir, STAMP)
            // Čas instalace se mění s každou aktualizací, s ní může přijít i novější databáze.
            val want = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
            if (!file.exists() || !stamp.exists() || stamp.readText() != want) {
                val tmp = File(dir, "$FILE.tmp")
                // AGP soubor .gz v assets při sestavení sám rozbalí a uloží jako asn.bin (ověřeno v APK 30. 11.),
                // zabalenou variantu necháváme jen jako zálohu, kdyby se to chování změnilo.
                val input = runCatching { context.assets.open(FILE) }.getOrNull()?.buffered(64 * 1024)
                    ?: GZIPInputStream(context.assets.open(ASSET).buffered(64 * 1024))
                input.use { src -> tmp.outputStream().use { src.copyTo(it, 64 * 1024) } }
                if (!tmp.renameTo(file)) error("Databázi sítí se nepodařilo uložit")
                stamp.writeText(want)
            }
            val buf = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
            AsnDb(buf).also { db = it }
        }.getOrNull()
    }
}
