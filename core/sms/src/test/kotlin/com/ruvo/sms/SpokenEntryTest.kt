package com.ruvo.sms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpokenEntryTest {
    private fun p(s: String, cats: List<String> = SpokenEntryParser.DEFAULT_CATEGORIES) = SpokenEntryParser.parse(s, cats)
    private fun rs(r: Int) = r * 100L

    // ---------- English ----------

    @Test fun spentOnGroceries() {
        val e = p("Spent 250 on groceries")
        assertEquals(rs(250), e.amount); assertEquals(false, e.incoming); assertEquals("Groceries", e.category); assertEquals("", e.what)
    }

    @Test fun itemThenAmount() {
        val e = p("chai 50")
        assertEquals(rs(50), e.amount); assertEquals(false, e.incoming); assertEquals("Food", e.category); assertEquals("Chai", e.what)
    }

    @Test fun keepsTheInnerWords() {
        val e = p("Uber to college 180")
        assertEquals(rs(180), e.amount); assertEquals("Transport", e.category); assertEquals("Uber to college", e.what)
        assertEquals("Transport", p("auto to college 40").category)
    }

    @Test fun receivedFromMomIsATopUp() {
        val e = p("received 2000 from mom")
        assertEquals(rs(2000), e.amount); assertEquals(true, e.incoming); assertNull(e.category); assertEquals("Mom", e.what); assertTrue(e.topUp)
    }

    @Test fun salaryIsNotATopUp() {
        val e = p("salary 8000 aayi")
        assertEquals(rs(8000), e.amount); assertEquals(true, e.incoming); assertFalse(e.topUp); assertEquals("Salary", e.what)
    }

    @Test fun moneyFromAFriendIsNotATopUp() {
        val e = p("received 500 from Riya")
        assertEquals(true, e.incoming); assertEquals("Riya", e.what); assertFalse(e.topUp)
    }

    @Test fun numberWords() {
        val e = p("two hundred and fifty rupees for lunch")
        assertEquals(rs(250), e.amount); assertEquals("Food", e.category); assertEquals("Lunch", e.what)
        assertEquals(rs(1500), p("fifteen hundred for books").amount)
        assertEquals(rs(25), p("twenty five rupees chai").amount)
    }

    @Test fun shortForms() {
        assertEquals(rs(1500), p("1.5k on shoes").amount)
        assertEquals("Shopping", p("1.5k on shoes").category)
        assertEquals(rs(2000), p("2 k for the trip").amount)
        assertEquals(rs(150000), p("1.5 lakh course fees").amount)
    }

    @Test fun rupeeSignsAndCommas() {
        val e = p("Rs. 1,200 paid for wifi bill")
        assertEquals(rs(1200), e.amount); assertEquals("Bills", e.category); assertEquals("Wifi bill", e.what)
        assertEquals(rs(450), p("₹450 Swiggy").amount)
        assertEquals("Food", p("₹450 Swiggy").category)
        assertEquals(rs(300), p("300/- auto").amount)
        assertEquals(12050L, p("120.50 rupees milk").amount)
    }

    @Test fun picksThePriceNotTheCount() {
        val e = p("2 coffee 240")
        assertEquals(rs(240), e.amount); assertEquals("2 coffee", e.what); assertEquals("Food", e.category)
        assertEquals(rs(80), p("one samosa 80").amount)
    }

    @Test fun gotPizzaIsASpend() {
        val e = p("got pizza for 300")
        assertEquals(false, e.incoming); assertEquals("Food", e.category); assertEquals("Pizza", e.what)
    }

    @Test fun sentAndGave() {
        val e = p("papa sent me 2000")
        assertEquals(true, e.incoming); assertEquals("Papa", e.what); assertTrue(e.topUp)
        assertEquals(false, p("sent 500 to Riya").incoming)
    }

    @Test fun oneOff() {
        val e = p("trip to goa 6000 one off")
        assertEquals(rs(6000), e.amount); assertTrue(e.oneOff); assertEquals("Trip to goa", e.what); assertEquals("Other", e.category)
        assertTrue(p("deposit 5000 one-time").oneOff)
    }

    @Test fun splitWithFriends() {
        val e = p("dinner 900 split with Riya and Kabir")
        assertTrue(e.shared); assertEquals(listOf("Riya", "Kabir"), e.sharedWith); assertEquals("Food", e.category); assertEquals("Dinner", e.what)
        val f = p("lunch with friends 600 split")
        assertTrue(f.shared); assertEquals(emptyList(), f.sharedWith); assertEquals("Lunch", f.what)
    }

    @Test fun rentIsFixed() {
        val e = p("rent 6000")
        assertEquals("Bills", e.category); assertTrue(e.fixed)
        assertFalse(p("recharge 199").fixed)
    }

    @Test fun subscriptionsAndOwnCategories() {
        assertEquals("Entertainment", p("netflix 199").category)
        assertEquals("Gym", p("gym 1200", SpokenEntryParser.DEFAULT_CATEGORIES + "Gym").category)
    }

    // ---------- Hindi (Devanagari) ----------

    @Test fun hindiSpend() {
        val e = p("खाने पर 250 रुपये खर्च किए")
        assertEquals(rs(250), e.amount); assertEquals(false, e.incoming); assertEquals("Food", e.category); assertEquals("खाने", e.what)
    }

    @Test fun hindiNumberWords() {
        val e = p("दो सौ पचास रुपये चाय")
        assertEquals(rs(250), e.amount); assertEquals("Food", e.category); assertEquals("चाय", e.what)
        assertEquals(rs(500), p("पांच सौ").amount)
        assertEquals(rs(500), p("पाँच सौ").amount)
        assertEquals(rs(2500), p("2 हज़ार 500 मिले").amount)
    }

    @Test fun hindiFractions() {
        val e = p("डेढ़ सौ का पेट्रोल")
        assertEquals(rs(150), e.amount); assertEquals("Transport", e.category); assertEquals("पेट्रोल", e.what)
        val rent = p("ढाई हजार किराया")
        assertEquals(rs(2500), rent.amount); assertEquals("Bills", rent.category); assertTrue(rent.fixed)
        assertEquals(rs(350), p("साढ़े तीन सौ की किताबें").amount)
        assertEquals("Education", p("साढ़े तीन सौ की किताबें").category)
    }

    @Test fun hindiMoneyFromHome() {
        val e = p("मम्मी ने 2000 भेजे")
        assertEquals(rs(2000), e.amount); assertEquals(true, e.incoming); assertEquals("मम्मी", e.what); assertTrue(e.topUp)
    }

    @Test fun devanagariDigits() {
        assertEquals(rs(250), p("२५० रुपये चाय").amount)
    }

    @Test fun aBillThatCameIsASpend() {
        val e = p("बिजली का बिल आया 800")
        assertEquals(false, e.incoming); assertEquals("Bills", e.category)
    }

    @Test fun shyHindiWordsNeedSauOrRupees() {
        // "एक" is also "a": here the price is 20, not 1.
        assertEquals(rs(20), p("एक चाय 20 रुपये").amount)
        assertEquals(rs(100), p("एक सौ रुपये").amount)
    }

    // ---------- Hinglish (Hindi in Latin letters) ----------

    @Test fun hinglishFromMummy() {
        val e = p("mummy ne 2000 bheje")
        assertEquals(rs(2000), e.amount); assertEquals(true, e.incoming); assertEquals("Mummy", e.what); assertTrue(e.topUp)
    }

    @Test fun hinglishSpend() {
        val e = p("chai pe 50 kharch kiye")
        assertEquals(rs(50), e.amount); assertEquals(false, e.incoming); assertEquals("Food", e.category); assertEquals("Chai", e.what)
    }

    @Test fun hinglishNumbers() {
        assertEquals(rs(2500), p("do hazaar paanch sau").amount)
        assertEquals(rs(125), p("sawa sau ka recharge").amount)
        assertEquals(rs(175), p("paune do sau").amount)
        assertEquals(rs(1500), p("dedh hazaar ki shopping").amount)
    }

    @Test fun pocketMoneyIsNotASpend() {
        val e = p("papa ne jeb kharch ke 1500 diye")
        assertEquals(true, e.incoming); assertTrue(e.topUp); assertEquals("Papa", e.what)
    }

    @Test fun iGaveIsASpend() {
        assertEquals(false, p("maine riya ko 500 diye").incoming)
        assertEquals(rs(500), p("maine riya ko 500 diye").amount)
    }

    @Test fun fromHome() {
        val e = p("ghar se 3000 aaye")
        assertEquals(true, e.incoming); assertTrue(e.topUp); assertEquals("Ghar", e.what)
    }

    @Test fun hinglishSplit() {
        val e = p("riya aur kabir ke saath pizza 600 split")
        assertTrue(e.shared); assertEquals(listOf("Riya", "Kabir"), e.sharedWith); assertEquals("Food", e.category)
    }

    // ---------- heard in Hindi mode: English words written in Devanagari ----------

    @Test fun devanagariEnglishSpend() {
        val e = p("मैंने लंच पर 250 स्पेंट किए")
        assertEquals(25000L, e.amount); assertEquals(false, e.incoming); assertEquals("Food", e.category)
    }

    @Test fun devanagariEnglishSplit() {
        val e = p("डिनर 900 स्प्लिट विद रिया एंड कबीर")
        assertEquals(90000L, e.amount); assertTrue(e.shared); assertEquals(listOf("रिया", "कबीर"), e.sharedWith)
    }

    @Test fun devanagariEnglishReceived() {
        val e = p("पापा ने 1500 सेंट किए")
        assertEquals(150000L, e.amount); assertEquals(true, e.incoming); assertTrue(e.topUp)
        assertEquals(true, p("सैलरी 12000 रिसीव्ड").incoming)
    }

    // ---------- nothing to read ----------

    @Test fun noAmount() {
        val e = p("hello")
        assertNull(e.amount)
        assertNull(p("pāñc").amount)
    }

    @Test fun onlyAnAmount() {
        val e = p("पांच सौ")
        assertNull(e.incoming); assertNull(e.category); assertEquals("", e.what)
    }

    @Test fun rupeesText() {
        assertEquals("250", SpokenEntryParser.rupeesText(25000))
        assertEquals("120.50", SpokenEntryParser.rupeesText(12050))
    }
}
