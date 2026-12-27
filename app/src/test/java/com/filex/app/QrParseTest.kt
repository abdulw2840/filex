package com.filex.app

import com.filex.app.core.qr.QrFields
import com.filex.app.core.qr.QrParse
import com.filex.app.core.qr.QrPayload
import com.filex.app.core.qr.QrType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/** A scanned code becomes the form's fields again, and never loses anything without saying so. */
class QrParseTest {
    private val zone = TimeZone.getDefault()
    @Before fun setUp() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata")) }
    @After fun tearDown() { TimeZone.setDefault(zone) }

    @Test fun everyKindMadeHereReadsBackTheSame() {
        val cases = listOf(
            QrType.TEXT to QrFields(text = " two\nlines; with : signs\\ "),
            QrType.URL to QrFields(url = "https://example.org/a?b=c%20d&e=f#g"),
            QrType.WIFI to QrFields(ssid = "Café; \"5G\"", wifiPassword = "a:b;c\\d,e", wifiSecurity = "WPA", wifiHidden = true),
            QrType.WIFI to QrFields(ssid = "Open net", wifiSecurity = "nopass"),
            QrType.CONTACT to QrFields(name = "Ana Maria Lopez", org = "Sun, Moon; Co", title = "Boss", phone = "+34 600 11", email = "a@b.es", website = "https://b.es", address = "Calle 1, Madrid", note = "line 1\nline 2"),
            QrType.EMAIL to QrFields(email = "me@x.org", subject = "Hi & bye?", body = "50% + ünï\nnext"),
            QrType.PHONE to QrFields(phone = "+49 30 1234"),
            QrType.SMS to QrFields(phone = "12345", body = "Meet at 10:30? ok"),
            QrType.LOCATION to QrFields(lat = "48.8584", lon = "-0.0001", place = "Tower (north)"),
            QrType.EVENT to QrFields(eventTitle = "Party, big; one", eventStart = "2026-12-31 18:30", eventEnd = "2027-01-01 02:00", eventLocation = "Home", eventNote = "Bring food;\nand drinks"),
        )
        for ((type, f) in cases) {
            val r = QrParse.parse(QrPayload.build(type, f)!!)
            assertEquals(type, r.type)
            assertEquals(f, r.fields)
            assertTrue("$type", r.whole)
        }
    }

    @Test fun codesFromOtherMakersAreUnderstood() {
        QrParse.parse("wifi:S:Home;P:12345678;;").let { assertEquals(QrType.WIFI, it.type); assertEquals("WPA", it.fields.wifiSecurity); assertTrue(it.whole) }
        QrParse.parse("WIFI:T:SAE;S:New;P:12345678;H:false;;").let { assertEquals("SAE", it.fields.wifiSecurity); assertFalse(it.fields.wifiHidden) }
        QrParse.parse("MECARD:N:Doe,John;TEL:+1555;EMAIL:j@d.com;;").let { assertEquals(QrType.CONTACT, it.type); assertEquals("John Doe", it.fields.name); assertEquals("+1555", it.fields.phone) }
        QrParse.parse("BEGIN:VCARD\r\nVERSION:2.1\r\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:M=C3=BCller;J=C3=B6rg\r\nTEL;WORK:123\r\nEND:VCARD").let {
            assertEquals("Jörg Müller", it.fields.name); assertEquals("123", it.fields.phone); assertTrue(it.whole)
        }
        QrParse.parse("MATMSG:TO:a@b.c;SUB:Hello;BODY:x\\;y;;").let { assertEquals(QrType.EMAIL, it.type); assertEquals("x;y", it.fields.body) }
        QrParse.parse("sms:+123?body=on%20my%20way").let { assertEquals(QrType.SMS, it.type); assertEquals("on my way", it.fields.body) }
        QrParse.parse("geo:0,0?q=48.85,2.35(Paris)").let { assertEquals("48.85", it.fields.lat); assertEquals("Paris", it.fields.place) }
        QrParse.parse("TEL:+441234").let { assertEquals(QrType.PHONE, it.type); assertEquals("+441234", it.fields.phone) }
    }

    @Test fun whatTheFormCannotHoldIsSaid() {
        assertFalse(QrParse.parse("BEGIN:VCARD\nVERSION:3.0\nFN:A B\nTEL:1\nTEL:2\nEND:VCARD").whole)
        assertFalse(QrParse.parse("BEGIN:VCARD\nFN:A B\nBDAY:19900101\nEND:VCARD").whole)
        assertFalse(QrParse.parse("mailto:a@b.c?cc=d@e.f&subject=x").whole)
        assertFalse(QrParse.parse("BEGIN:VEVENT\nSUMMARY:x\nDTSTART:20261231T100000\nRRULE:FREQ=WEEKLY\nEND:VEVENT").whole)
        // Another time zone: the right moment on this phone (UTC+5:30), and said to be not the same text.
        QrParse.parse("BEGIN:VCALENDAR\nVERSION:2.0\nBEGIN:VEVENT\nSUMMARY:Call\nDTSTART:20261231T200000Z\nEND:VEVENT\nEND:VCALENDAR").let {
            assertEquals("2027-01-01 01:30", it.fields.eventStart); assertFalse(it.whole)
        }
    }

    @Test fun everythingElseStaysExactlyAsScanned() {
        for (t in listOf("hello", " spaced ", "www.example.org", "javascript:alert(1)", "intent://x#Intent;end", "file:///data/x", "WIFI:T:WPA2-EAP;S:Work;E:PEAP;;", "WIFI:", "BEGIN:VCARD", "BEGIN:VEVENT\nDTSTART:nonsense\nEND:VEVENT", "geo:here", "mailto:", "4006381333931")) {
            val r = QrParse.parse(t)
            assertEquals(t, QrType.TEXT, r.type)
            assertEquals(t, r.fields.text)
            assertTrue(t, r.whole)
        }
    }

    @Test fun tinyCoordinatesAreWrittenPlainly() {
        assertEquals("geo:0.00001,-12.5", QrPayload.build(QrType.LOCATION, QrFields(lat = "0.00001", lon = "-12.50")))
    }
}
