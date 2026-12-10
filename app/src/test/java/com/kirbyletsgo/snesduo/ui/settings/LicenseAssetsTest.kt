package com.kirbyletsgo.snesduo.ui.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LicenseAssetsTest {
    private val assets = ApplicationProvider.getApplicationContext<Application>().assets
    private val sourceDir = File("src/main/assets/${Credits.LICENSES_DIR}")

    private val referenced = Credits.software.flatMap { listOfNotNull(it.licenseFile, it.noticeFile) }.toSet()

    @Test fun `every software credit's license and notice texts are bundled and not blank`() {
        for (credit in Credits.software) checkNotNull(credit.licenseFile) { credit.name }
        for (file in referenced) {
            val text = assets.open("${Credits.LICENSES_DIR}/$file").use { it.readBytes().decodeToString() }
            assertTrue("$file is blank", text.isNotBlank())
        }
    }

    @Test fun `no license file is left unused`() {
        assertEquals(referenced, assets.list(Credits.LICENSES_DIR).orEmpty().toSet())
    }

    @Test fun `copies match their sources in the repo`() {
        val copies = mapOf(
            "GPL-3.0.txt" to "../LICENSE",
            "bsnes.txt" to "../engine/bsnes/LICENSE.txt",
            "sameboy.txt" to "../engine/bsnes/bsnes/gb/LICENSE",
            "lz4.txt" to "../engine/third_party/lz4/LICENSE",
            "rcheevos.txt" to "../engine/third_party/rcheevos/LICENSE"
        )
        for ((asset, source) in copies) {
            assertArrayEquals(asset, File(source).readBytes(), File(sourceDir, asset).readBytes())
        }
    }

    @Test fun `extracts keep their source's copyright line`() {
        // (asset, source, line): blargg.txt carries two notices, so this is a list rather than a map.
        val extracts = listOf(
            Triple("lua.txt", "../engine/third_party/lua/src/lua.h", "Copyright (C) 1994-2024 Lua.org, PUC-Rio."),
            Triple(
                "libretro-h.txt",
                "../engine/bsnes/bsnes/target-libretro/libretro.h",
                "Copyright (C) 2010-2018 The RetroArch team"
            ),
            Triple("lzma-sdk.txt", "../engine/bsnes/bsnes/lzma/7z.h", "Igor Pavlov : Public domain"),
            Triple("blargg.txt", "../engine/bsnes/bsnes/sfc/dsp/SPC_DSP.cpp", "Copyright (C) 2007 Shay Green"),
            Triple(
                "blargg.txt",
                "../engine/bsnes/bsnes/filter/snes_ntsc/snes_ntsc_impl.h",
                "Copyright (C) 2006 Shay Green"
            )
        )
        for ((asset, source, line) in extracts) {
            assertTrue("$source changed: re-extract $asset", line in File(source).readText())
            assertTrue("$asset lacks its notice", line in File(sourceDir, asset).readText())
        }
    }

    @Test fun `the Apache, LGPL and MPL texts are the canonical ones`() {
        val pinned = mapOf(
            "Apache-2.0.txt" to "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
            "LGPL-2.1.txt" to "20e50fe7aae3e56378ebf0417d9de904f55a0e61e4df315333e632a4d3555d95",
            // https://www.mozilla.org/media/MPL/2.0/index.txt
            "MPL-2.0.txt" to "3f3d9e0024b1921b067d6f7f88deb4a60cbe7a78e76c64e3f1d7fc3b779b9d04"
        )
        for ((file, sha256) in pinned) {
            val digest = MessageDigest.getInstance("SHA-256").digest(File(sourceDir, file).readBytes())
            assertEquals(file, sha256, digest.joinToString("") { "%02x".format(it) })
        }
    }

    @Test fun `the Public Suffix List notice matches the OkHttp it comes with`() {
        // OkHttp's jar carries publicsuffixes.gz and this NOTICE; bumping OkHttp means re-checking both.
        val notice = checkNotNull(okhttp3.OkHttp::class.java.getResource("/okhttp3/internal/publicsuffix/NOTICE")) {
            "OkHttp no longer bundles the Public Suffix List NOTICE: re-check the Public Suffix List credit"
        }.readText()
        val asset = File(sourceDir, "publicsuffix.txt").readText()
        assertTrue("OkHttp's publicsuffix NOTICE changed: update publicsuffix.txt", notice.trim() in asset)
        assertTrue("re-check publicsuffix.txt for the new OkHttp", okhttp3.OkHttp.VERSION in asset)
    }

    @Test fun `NOTICE names every software credit`() {
        val notice = File("../NOTICE").readText()
        for (credit in Credits.software) assertTrue(credit.name, credit.name in notice)
    }
}
