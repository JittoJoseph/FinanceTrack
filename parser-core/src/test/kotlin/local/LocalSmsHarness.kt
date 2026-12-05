package local

import com.pennywiseai.parser.core.bank.BankParserFactory
import java.io.File
import java.util.Base64
import org.junit.jupiter.api.Test

/** Local only (git-excluded): runs a real SMS dump through the parsers. */
class LocalSmsHarness {
    @Test
    fun dump() {
        val input = System.getenv("SMS_TSV") ?: return
        val out = File(System.getenv("SMS_OUT")!!).printWriter()
        File(input).forEachLine { line ->
            val (id, sender, ts, b64) = line.split('\t')
            val body = String(Base64.getDecoder().decode(b64))
            val parser = BankParserFactory.getParser(sender) ?: return@forEachLine
            val p = runCatching { parser.parse(body, sender, ts.toLong()) }.getOrNull()
            if (p == null) { out.println("$id\t$sender\t$ts\t${parser.getBankName()}\tNOPARSE"); return@forEachLine }
            out.println(listOf(id, sender, ts, p.bankName, p.type, p.amount, p.accountLast4, p.isFromCard, p.merchant, p.balance, p.creditLimit, p.fromAccount, p.toAccount).joinToString("\t"))
        }
        out.close()
    }
}
