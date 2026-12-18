package app.okur.engine

import org.junit.Assert.*
import org.junit.Test

/** The sample feeds follow the structure of Goodreads' public `review/list_rss` output (written from its documented elements, not captured live). */
class GoodreadsRssTest {
    private fun failing(block: () -> Unit): GoodreadsFeedException { try { block() } catch (e: GoodreadsFeedException) { return e }; fail("GoodreadsFeedException bekleniyordu"); throw IllegalStateException() }
    private fun item(id: Long, title: String, extra: String = "") = """
        <item>
          <guid><![CDATA[https://www.goodreads.com/review/show/9$id?utm_medium=api]]></guid>
          <pubDate><![CDATA[Wed, 05 Jul 2023 10:11:12 -0700]]></pubDate>
          <title>$title</title>
          <link><![CDATA[https://www.goodreads.com/review/show/9$id?utm_medium=api&utm_source=rss]]></link>
          <book_id>$id</book_id>
          <book_image_url><![CDATA[https://i.gr-assets.com/images/S/c/$id._SX98_.jpg]]></book_image_url>
          <book_small_image_url><![CDATA[https://i.gr-assets.com/images/S/c/$id._SY75_.jpg]]></book_small_image_url>
          <book_medium_image_url><![CDATA[https://i.gr-assets.com/images/S/c/$id._SX98_.jpg]]></book_medium_image_url>
          <book_large_image_url><![CDATA[https://i.gr-assets.com/images/S/c/$id.jpg]]></book_large_image_url>
          <book_description><![CDATA[Bir açıklama <br/> var.]]></book_description>
          <book id="$id"><num_pages>321</num_pages></book>
          <author_name>Haruki Murakami</author_name>
          <isbn><![CDATA[9750719387]]></isbn>
          <isbn13><![CDATA[9789750719387]]></isbn13>
          <average_rating>4.05</average_rating>
          <book_published>2000</book_published>
          <user_name>muhsin</user_name>
          <user_rating>4</user_rating>
          <user_read_at><![CDATA[Sat, 04 Mar 2023 00:00:00 -0800]]></user_read_at>
          <user_date_added><![CDATA[Mon, 27 Feb 2023 08:00:00 -0800]]></user_date_added>
          <user_shelves>favorites, to-read</user_shelves>
          $extra
        </item>"""
    private fun feed(vararg items: String) = """<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel><title>Muhsin's bookshelf: read</title><link>https://www.goodreads.com/review/list/59856911</link>${items.joinToString("")}</channel></rss>"""

    @Test fun parsesAllProvidedFields() {
        val b = GoodreadsRss.parse(feed(item(11, "Norveç Ormanı")))[0]
        assertEquals(11L, b.bookId); assertEquals("Norveç Ormanı", b.title); assertEquals("Haruki Murakami", b.author)
        assertEquals("9750719387", b.isbn); assertEquals("9789750719387", b.isbn13)
        assertEquals("https://i.gr-assets.com/images/S/c/11.jpg", b.cover)
        assertEquals(4.05f, b.averageRating!!, 0.001f); assertEquals(4, b.userRating); assertEquals(321, b.pages); assertEquals("2000", b.published)
        assertEquals(listOf("favorites", "to-read"), b.otherShelves)
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = b.readAt }
        assertEquals(2023, c.get(java.util.Calendar.YEAR)); assertEquals(java.util.Calendar.MARCH, c.get(java.util.Calendar.MONTH)); assertTrue(b.dateAdded in 1L until b.readAt)
    }

    @Test fun missingValuesStayEmpty() {
        val x = """<item><title>Başlık</title><book_id>5</book_id><author_name>Y</author_name><isbn></isbn><isbn13><![CDATA[]]></isbn13><average_rating>0.00</average_rating><user_rating>0</user_rating><user_read_at></user_read_at><book_large_image_url>https://s.gr-assets.com/assets/nophoto/book/111x148-bcc042a9c91a29c1d680899eff700a03.png</book_large_image_url></item>"""
        val b = GoodreadsRss.parse(feed(x))[0]
        assertEquals("", b.isbn); assertEquals("", b.isbn13); assertNull(b.averageRating); assertEquals(0, b.userRating); assertEquals(0L, b.readAt); assertEquals("", b.cover); assertEquals(0, b.pages)
    }

    @Test fun skipsEntriesWithoutIdOrTitleAndSurvivesOddMarkup() {
        val list = GoodreadsRss.parse(feed("<item><title>Kimliksiz</title></item>", "<item><book_id>7</book_id></item>", item(8, "Tamam"), "<item><title>Yarım"))
        assertEquals(listOf(8L), list.map { it.bookId })
    }

    @Test fun emptyShelfIsAnEmptyList() { assertEquals(0, GoodreadsRss.parse(feed()).size) }

    @Test fun nonRssAnswersAreParseErrors() {
        val login = failing { GoodreadsRss.parse("<!DOCTYPE html><html><body>Sign in</body></html>") }
        assertEquals(FeedProblem.PARSE, login.problem)
        assertEquals(FeedProblem.EMPTY, failing { GoodreadsRss.parse("  ") }.problem)
        assertEquals(FeedProblem.PARSE, failing { GoodreadsRss.parse("<?xml version=\"1.0\"?><error>no</error>") }.problem)
    }

    @Test fun recognisesProfiles() {
        assertEquals("59856911", GoodreadsRss.profile("https://www.goodreads.com/user/show/59856911-muhsin-ulusoy")!!.userId)
        assertEquals("59856911", GoodreadsRss.profile(" 59856911 ")!!.userId)
        val rss = GoodreadsRss.profile("https://www.goodreads.com/review/list_rss/59856911?key=AbC_12-x&shelf=%23ALL%23")!!
        assertEquals("59856911", rss.userId); assertEquals("AbC_12-x", rss.key)
        assertEquals("59856911", GoodreadsRss.profile("goodreads.com/review/list/59856911?shelf=read")!!.userId)
        assertNull(GoodreadsRss.profile("https://example.com/user/show/1")); assertNull(GoodreadsRss.profile("muhsin")); assertNull(GoodreadsRss.profile(""))
        assertEquals("https://www.goodreads.com/review/list_rss/59856911?shelf=to-read&per_page=100&page=2", GoodreadsRss.feedUrl("59856911", "to-read", 2, 100))
        assertTrue(GoodreadsRss.feedUrl("1", "read", 1, 50, "K").endsWith("&key=K"))
    }

    private fun s(id: Long, shelf: String, rating: Int = 0, title: String = "K$id") =
        GoodreadsRss.Stored(GoodreadsItem(id, title, "A", "", "", "", null, rating, 0, 0, 0, "", "", emptyList()), shelf)

    @Test fun planDetectsNewChangedAndGone() {
        val old = listOf(s(1, "to-read"), s(2, "read", 3), s(3, "currently-reading"), s(4, "read"))
        val now = listOf(s(1, "currently-reading"), s(2, "read", 5), s(5, "to-read"), s(4, "read"))
        val p = GoodreadsRss.plan(old, now, GoodreadsRss.SHELVES.toSet())
        assertEquals(1, p.added); assertEquals(2, p.updated); assertEquals(listOf(3L), p.removed)
        assertEquals(setOf(1L, 2L, 5L), p.upserts.map { it.item.bookId }.toSet())
    }

    @Test fun anOutageOfOneShelfDeletesNothing() {
        val old = listOf(s(1, "to-read"), s(2, "read"))
        val p = GoodreadsRss.plan(old, listOf(s(2, "read")), setOf("read"))
        assertEquals(0, p.added); assertEquals(0, p.updated); assertTrue(p.removed.isEmpty())
    }

    @Test fun neverTwoRecordsForTheSameBook() {
        val p = GoodreadsRss.plan(emptyList(), listOf(s(1, "read"), s(1, "to-read"), s(1, "read")), GoodreadsRss.SHELVES.toSet())
        assertEquals(1, p.added); assertEquals(1, p.upserts.size)
        val again = GoodreadsRss.plan(p.upserts, listOf(s(1, "read"), s(1, "to-read")), GoodreadsRss.SHELVES.toSet())
        assertEquals(0, again.added + again.updated)
    }

    @Test fun readsTheCsvExport() {
        val csv = "\uFEFFBook Id,Title,Author,Author l-f,Additional Authors,ISBN,ISBN13,My Rating,Average Rating,Publisher,Binding,Number of Pages,Year Published,Original Publication Year,Date Read,Date Added,Bookshelves,Bookshelves with positions,Exclusive Shelf,My Review\r\n" +
            "11,\"Norveç Ormanı, Cilt 1\",Haruki Murakami,\"Murakami, Haruki\",,\"=\"\"9750719387\"\"\",\"=\"\"9789750719387\"\"\",4,4.05,Doğan,Paperback,321,2000,1987,2023/03/04,2023/02/27,\"favorites, x\",,read,\"iki\nsatır \"\"yorum\"\"\"\r\n" +
            "12,Yeni,Biri,\"B, A\",,\"=\"\"\"\"\",\"=\"\"\"\"\",0,0.00,,,,,,,2023/05/01,,,to-read,\r\n" +
            "13,Özel,Biri,\"B, A\",,,,0,3.5,,,,,,,2023/05/01,,,my-custom-shelf,\r\n"
        val l = GoodreadsRss.parseCsv(csv)
        assertEquals(listOf(11L, 12L), l.map { it.item.bookId })
        val a = l[0]; assertEquals("Norveç Ormanı, Cilt 1", a.item.title); assertEquals("9789750719387", a.item.isbn13); assertEquals(4, a.item.userRating)
        assertEquals("read", a.shelf); assertEquals(321, a.item.pages); assertTrue(a.item.readAt > 0); assertEquals(listOf("favorites", "x"), a.item.otherShelves)
        assertEquals("", l[1].item.isbn); assertNull(l[1].item.averageRating); assertEquals("to-read", l[1].shelf)
        assertEquals(FeedProblem.PARSE, failing { GoodreadsRss.parseCsv("a,b\n1,2") }.problem)
        assertEquals(FeedProblem.EMPTY, failing { GoodreadsRss.parseCsv("") }.problem)
    }

    private fun row(id: Long, title: String, stars: String = "really liked it") = """
      <tr id="review_9$id" class="bookalike review">
        <td class="field cover"><div class="value"><a href="/book/show/$id"><img src="https://i.gr-assets.com/images/S/c/$id._SX50_.jpg" alt="$title"></a></div></td>
        <td class="field title"><div class="value"><a href="/book/show/$id-x" title="$title">$title <span class="darkGreyText">(Seri, #1)</span></a></div></td>
        <td class="field author"><div class="value"><a href="/author/show/1">Murakami, Haruki</a> *</div></td>
        <td class="field isbn"><div class="value">9750719387</div></td>
        <td class="field isbn13"><div class="value">9789750719387</div></td>
        <td class="field num_pages"><div class="value">321 pp</div></td>
        <td class="field avg_rating"><div class="value">4.05</div></td>
        <td class="field date_pub"><div class="value">Jan 01, 2000</div></td>
        <td class="field rating"><div class="value"><span class="staticStars notranslate" title="$stars"></span></div></td>
        <td class="field date_read"><div class="value"><span class="date_read_value">Mar 04, 2023</span></div></td>
        <td class="field date_added"><div class="value"><span title="Feb 27, 2023">Feb 27, 2023</span></div></td>
      </tr>"""
    private fun page(vararg rows: String) = "<html><head><title>Books</title></head><body><table id=\"books\"><tbody id=\"booksBody\">${rows.joinToString("")}</tbody></table></body></html>"

    @Test fun readsTheShelfPage() {
        val l = GoodreadsRss.parseShelfHtml(page(row(11, "Norveç Ormanı"), row(12, "İkinci", "it was ok")), "read")
        assertEquals(listOf(11L, 12L), l.map { it.item.bookId })
        val b = l[0].item
        assertEquals("Norveç Ormanı", b.title); assertEquals("Haruki Murakami", b.author); assertEquals("9789750719387", b.isbn13); assertEquals(4, b.userRating); assertEquals(2, l[1].item.userRating)
        assertEquals(321, b.pages); assertEquals(4.05f, b.averageRating!!, 0.001f); assertEquals("https://i.gr-assets.com/images/S/c/11.jpg", b.cover)
        assertTrue(b.readAt > b.dateAdded && b.dateAdded > 0); assertEquals("read", l[0].shelf)
    }

    @Test fun shelfPageEdgeCases() {
        assertEquals(0, GoodreadsRss.parseShelfHtml(page(), "to-read").size)
        assertEquals(FeedProblem.DENIED, failing { GoodreadsRss.parseShelfHtml("<html><head><title>Sign in</title></head><body><form action=\"/user/sign_in\"></form></body></html>", "read") }.problem)
        assertEquals(FeedProblem.PARSE, failing { GoodreadsRss.parseShelfHtml("<html><body><p>başka bir sayfa</p></body></html>", "read") }.problem)
    }
}
