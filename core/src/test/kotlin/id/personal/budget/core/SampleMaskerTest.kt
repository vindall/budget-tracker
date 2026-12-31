package id.personal.budget.core

import kotlin.test.Test
import kotlin.test.assertEquals

/** Texts here are made up to exercise the masker. They are not real bank wording. */
class SampleMaskerTest {
    private fun check(input: String, expected: String, vararg always: String) =
        assertEquals(expected, SampleMasker.mask(input, always.toList()))

    @Test fun `keeps transaction amounts, dates and times`() {
        listOf(
            "Bayar Rp45.000 berhasil",
            "Rp 45.000,00 pada 31/12/2026 10:20:30",
            "IDR 45,000.00 on 2026-12-31 10.20",
            "Rp1500000 diterima",
            "Total 1.500.000",
        ).forEach { check(it, it) }
    }

    @Test fun `masks account, card and phone numbers`() {
        check("Rek 1234567890", "Rek 0000000000")
        check("Kartu 1234 5678 9012 3456", "Kartu 0000 0000 0000 0000")
        check("Kartu ****1234", "Kartu ****0000")
        check("Rek xxxx1234", "Rek xxxx0000")
        check("HP 0812-3456-7890", "HP 0000-0000-0000")
        check("31/12/26 1234567890", "31/12/26 0000000000")
    }

    @Test fun `masks balances but not balance changes`() {
        check("Bayar Rp45.000. Saldo: Rp1.234.567", "Bayar Rp45.000. Saldo: Rp0.000.000")
        check("Sisa saldo kamu Rp 1.234.567,00", "Sisa saldo kamu Rp 0.000.000,00")
        check("Your balance is IDR 45,000.00", "Your balance is IDR 00,000.00")
        check("Saldo 98.765", "Saldo 00.000")
        check("Saldo bertambah Rp50.000", "Saldo bertambah Rp50.000")
    }

    @Test fun `masks likely names`() {
        check("Transfer ke BUDI SANTOSO Rp50.000", "Transfer ke XXXX XXXXXXX Rp50.000")
        check("Dari Budi Santoso berhasil", "Dari Xxxx Xxxxxxx berhasil")
        check("Transfer ke Rp50.000", "Transfer ke Rp50.000")
        check("Halo, Budi!", "Halo, Xxxx!")
    }

    @Test fun `masks the user's own words and emails`() {
        check("budi, Budiman dan BUDI", "xxxx, Budiman dan XXXX", "Budi")
        check("a.b1@mail.com", "x.x0@xxxx.xxx")
        check("teks", "teks", "", " ")
    }
}
