package org.photocleaner.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * نظام التصميم الموحّد v1.0 — منظف الصور.
 *
 * الملف ده المصدر الوحيد للتوكنز: أي لون أو حجم خط أو مسافة أو نصف قطر لازم ييجي من هنا.
 * ممنوع Color(0x…) أو حجم خط مكتوب بالإيد في أي شاشة.
 *
 * الهوية: كحلي #0E2147 + ذهبي #C9A968 (زي ما هي).
 */

object DsColor {
    // ---------- الهوية ----------
    val brand: Color = Color(0xFF0E2147)          // كحلي — لون الهوية
    val brandStrong: Color = Color(0xFF0A1834)    // أغمق ١٢٪ للضغط
    val brandSoft: Color = Color(0xFFE8EDF6)      // خلفية خفيفة من الهوية
    val brandOverlay: Color = Color(0x660E2147)   // طبقة تحديد فوق الصور
    val gold: Color = Color(0xFFC9A968)           // الثانوي
    val onBrand: Color = Color(0xFFFFFFFF)        // نص فوق الهوية
    val onBrandMuted: Color = Color(0xFFBFD0EA)   // نص ثانوي فوق الهوية

    // ---------- الحياد (فاتح — الوضع الأساسي) ----------
    val bg: Color = Color(0xFFF7F7F8)
    val surface: Color = Color(0xFFFFFFFF)
    val surface2: Color = Color(0xFFF1F2F4)
    val border: Color = Color(0xFFE3E5EA)
    val borderStrong: Color = Color(0xFFD2D5DC)
    val text: Color = Color(0xFF14161A)
    val textDim: Color = Color(0xFF3A4048)
    val textMuted: Color = Color(0xFF5C636E)
    val textInverse: Color = Color(0xFFFFFFFF)

    // ---------- الحياد (داكن) ----------
    val darkBg: Color = Color(0xFF08090B)
    val darkSurface: Color = Color(0xFF14161A)
    val darkSurface2: Color = Color(0xFF1C1F25)
    val darkText: Color = Color(0xFFF2EEE4)
    val darkTextMuted: Color = Color(0xFF918C81)

    // ---------- الحالات ----------
    val success: Color = Color(0xFF0E7C5A)
    val successSoft: Color = Color(0xFFE2F5EC)
    val warning: Color = Color(0xFFB45309)
    val warningSoft: Color = Color(0xFFFDF2E0)
    val danger: Color = Color(0xFFB42318)
    val dangerSoft: Color = Color(0xFFFBE6EA)
    val info: Color = Color(0xFF1D4ED8)
    val infoSoft: Color = Color(0xFFE6EFFC)

    // ---------- تصحيح التباين (مراجعة ٢٩ ديسمبر) ----------
    /** هوية تصلح نصًا/أيقونة على الخلفية الداكنة: 11.38:1 على #08090B (الكحلي نفسه 1.26:1). */
    val brandAccessible: Color = Color(0xFFA8C6F0)
    /** حدود الحقول والأزرار: 3:1. #80868F = 3.67:1 على الأبيض، #6B7380 = 4.16:1 على #08090B. */
    val borderControlLight: Color = Color(0xFF80868F)
    val borderControlDark: Color = Color(0xFF6B7380)
    /** على الخلفية الداكنة الظل الأسود الخفيف مش مرئي: حد شعري أبيض ٨٪ + ظل أقوى للعائم. */
    val hairline: Color = Color(0x14FFFFFF)
    val shadowFloat: Color = Color(0x66000000)
    /** حالات: معطّل وضغط. */
    val disabledBgLight: Color = Color(0xFFEDEFF2)
    val disabledTextLight: Color = Color(0xFF8A8F98)
    val disabledBgDark: Color = Color(0xFF23262C)
    val disabledTextDark: Color = Color(0xFF8B8F97)
    val pressedOverlay: Color = Color(0x1FFFFFFF)

    // ---------- طبقات شفافة موحّدة (بدل الأرقام المتفرقة) ----------
    val scrimSoft: Color = Color(0x99FFFFFF)    // ٦٠٪ أبيض — تعطيل بصري
    val scrimStrong: Color = Color(0xDD000000)  // ٨٧٪ أسود — نص شارة فوق صورة
    val overlaySoft: Color = Color(0x14FFFFFF)  // ٨٪ أبيض — تظليل خفيف
}

/** مسافات على مقياس 4px. */
object DsSpace {
    val xxs = 4.dp
    val xs = 8.dp
    val s = 12.dp
    val m = 16.dp
    val l = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** أنصاف الأقطار. */
object DsRadius {
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 22.dp
    val pill = 999.dp
}

/** سلّم الخطوط: ٧ أحجام بس. */
object DsType {
    val display = 32.sp
    val h1 = 26.sp
    val h2 = 21.sp
    val h3 = 18.sp
    val body = 16.sp
    val sm = 14.sp
    val xs = 12.sp
}

/** خط عربي مستضاف جوّا التطبيق (Alexandria، ملف متغيّر بأوزان ٤٠٠/٦٠٠/٧٠٠). */
@OptIn(ExperimentalTextApi::class)
object DsFont {
    private fun alex(weight: FontWeight, axis: Int): Font = Font(
        R.font.alexandria,
        weight = weight,
        variationSettings = FontVariation.Settings(FontVariation.weight(axis))
    )

    val family: FontFamily = FontFamily(
        alex(FontWeight.Normal, 400),
        alex(FontWeight.SemiBold, 600),
        alex(FontWeight.Bold, 700)
    )
}

/** مساحة اللمس مفصولة عن ارتفاع المكوّن: الاتنين مش نفس الرقم. */
object DsSize {
    val touchTarget = 44.dp
    val control = 48.dp
}
