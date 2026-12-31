package id.personal.budget.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Texts here are made up to exercise the filter. They are not real bank wording. */
class OtpFilterTest {
    @Test fun `discards messages carrying a code`() {
        listOf(
            "Kode OTP: 123456. Berlaku 5 menit.",
            "OTP 1234",
            "Your verification code is 123-456",
            "Kode verifikasi 12 34 56",
            "Kode kamu adalah 482913",
            "Your code is 4829",
            "OTP 654321 untuk transaksi Rp500.000",
            "123456 is your one-time password",
            "PIN sementara 998877",
            "Kode verifikasi\n1 2 3 4 5 6",
        ).forEach { assertTrue(OtpFilter.isOtp(it), it) }
    }

    @Test fun `keeps messages without a code`() {
        listOf(
            "Pembayaran Rp45.000 berhasil",
            "Rp 1.500.000,00 masuk 31/12/2026 10:20:30",
            "Pakai kode promo HEMAT50 untuk diskon",
            "Kode promo 12345 berlaku hari ini",
            "Rp50.000 dari ****1234 pada 31 Des 2026 10.15. Jangan bagikan OTP atau PIN",
            "Transfer IDR 45,000.00 ref 123456",
            "Login baru di perangkat lain",
        ).forEach { assertFalse(OtpFilter.isOtp(it), it) }
    }

    @Test fun `leans towards discarding when a loose number sits beside an OTP warning`() {
        assertTrue(OtpFilter.isOtp("Rp50.000 ref 123456. Jangan bagikan OTP"))
    }
}
