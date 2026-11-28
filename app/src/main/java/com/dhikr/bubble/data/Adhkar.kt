package com.dhikr.bubble.data

/** A dhikr from the built-in library, with the number of times it is usually said. */
data class Thikr(val text: String, val count: Int)

/** Built-in adhkar. Added as bubbles on first launch (and on update for existing users). */
object Adhkar {

    val SUBHAN = Thikr("سبحان الله", 33)
    val HAMD = Thikr("الحمد لله", 33)
    val AKBAR = Thikr("الله أكبر", 34)
    val TAHLEEL = Thikr("لا إله إلا الله", 100)
    val TAHLEEL_FULL = Thikr(
        "لا إله إلا الله وحده لا شريك له، له الملك وله الحمد وهو على كل شيء قدير", 10
    )
    val ISTIGHFAR = Thikr("أستغفر الله", 100)
    val ISTIGHFAR_TAWBA = Thikr("أستغفر الله وأتوب إليه", 100)
    val SUBHAN_BIHAMDIH = Thikr("سبحان الله وبحمده", 100)
    val SUBHAN_AZEEM = Thikr("سبحان الله وبحمده، سبحان الله العظيم", 100)
    val HAWQALA = Thikr("لا حول ولا قوة إلا بالله", 100)
    val SALAWAT = Thikr("اللهم صلِّ وسلم على نبينا محمد", 10)
    val BAQIYAT = Thikr("سبحان الله، والحمد لله، ولا إله إلا الله، والله أكبر", 100)
    val HASBI = Thikr("حسبي الله لا إله إلا هو، عليه توكلت وهو رب العرش العظيم", 7)
    val RADEETU = Thikr("رضيت بالله ربًا، وبالإسلام دينًا، وبمحمد صلى الله عليه وسلم نبيًا", 3)
    val BISMILLAH = Thikr(
        "بسم الله الذي لا يضر مع اسمه شيء في الأرض ولا في السماء وهو السميع العليم", 3
    )
    val ADADA_KHALQIH = Thikr(
        "سبحان الله وبحمده، عدد خلقه، ورضا نفسه، وزنة عرشه، ومداد كلماته", 3
    )
    val YUNUS = Thikr("لا إله إلا أنت سبحانك إني كنت من الظالمين", 100)
    val AFW = Thikr("اللهم إنك عفو تحب العفو فاعفُ عني", 100)

    /** Every built-in dhikr, in the order they are added. */
    val ALL = listOf(
        SUBHAN, HAMD, AKBAR, TAHLEEL, ISTIGHFAR, SUBHAN_BIHAMDIH, HAWQALA, SALAWAT,
        BAQIYAT, ISTIGHFAR_TAWBA, SUBHAN_AZEEM, TAHLEEL_FULL, YUNUS, AFW,
        HASBI, RADEETU, BISMILLAH, ADADA_KHALQIH,
    )

    /** Built-in routines: a name and its steps. */
    val ROUTINES: List<Pair<String, List<Thikr>>> = listOf(
        "تسبيح بعد الصلاة" to listOf(SUBHAN, HAMD, AKBAR, Thikr(TAHLEEL_FULL.text, 1)),
        "أذكار الصباح والمساء" to listOf(
            HASBI, RADEETU, BISMILLAH, ADADA_KHALQIH,
            Thikr(TAHLEEL_FULL.text, 10), Thikr(SUBHAN_BIHAMDIH.text, 100), Thikr(ISTIGHFAR_TAWBA.text, 100),
        ),
        "الباقيات الصالحات" to listOf(
            Thikr(SUBHAN.text, 100), Thikr(HAMD.text, 100), Thikr(TAHLEEL.text, 100), Thikr(AKBAR.text, 100),
        ),
    )

    /** Long texts don't fit a small bubble well; those start out showing a symbol. */
    fun showFor(text: String) = if (text.length > 30) Dhikr.SHOW_SYMBOL else Dhikr.SHOW_NAME
}
