package org.photocleaner.app

import androidx.compose.ui.graphics.Color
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
 * ممنوع Color(0x…) أو 12.sp مكتوبين بالإيد في أي شاشة.
 *
 * الهوية: كحلي #0E2147 + ذهبي #C9A968 (زي ما هي).
 */

object DsColor {
    // ---------- الهوية ----------
    val brand = Color(0xFF0E2147)          // كحلي — لون الهوية
    val brandStrong = Color(0xFF0A1834)    // أغمق ١٢٪ للضغط
    val brandSoft = DsColor.brandSoft      // خلفية خفيفة من الهوية
    val brandOverlay = DsColor.brandOverlay   // طبقة تحديد فوق الصور
    val gold = Color(0xFFC9A968)           // الثانوي
    val onBrand = Color(0xFFFFFFFF)        // نص فوق الهوية
    val onBrandMuted = DsColor.onBrandMuted   // نص ثانوي فوق الهوية

    // ---------- الحياد (فاتح — الوضع الأساسي) ----------
    val bg = Color(0xFFF7F7F8)
    val surface = Color(0xFFFFFFFF)
    val surface2 = Color(0xFFF1F2F4)
    val border = Color(0xFFE3E5EA)
    val borderStrong = Color(0xFFD2D5DC)
    val text = Color(0xFF14161A)
    val textDim = Color(0xFF3A4048)
    val textMuted = Color(0xFF5C636E)
    val textInverse = Color(0xFFFFFFFF)

    // ---------- الحياد (داكن) ----------
    val darkBg = Color(0xFF08090B)
    val darkSurface = Color(0xFF14161A)
    val darkSurface2 = Color(0xFF1C1F25)
    val darkText = Color(0xFFF2EEE4)
    val darkTextMuted = Color(0xFF918C81)

    // ---------- الحالات ----------
    val success = Color(0xFF0E7C5A)
    val successSoft = Color(0xFFE2F5EC)
    val warning = Color(0xFFB45309)
    val warningSoft = Color(0xFFFDF2E0)
    val danger = Color(0xFFB42318)
    val dangerSoft = Color(0xFFFBE6EA)
    val info = Color(0xFF1D4ED8)
    val infoSoft = Color(0xFFE6EFFC)

    // ---------- طبقات شفافة موحّدة (بدل الأرقام المتفرقة) ----------
    val scrimSoft = DsColor.scrimSoft   // ٦٠٪ أبيض — تعطيل بصري
    val scrimStrong = DsColor.scrimStrong // ٨٧٪ أسود — نص شارة فوق صورة
    val overlaySoft = Color(0x14FFFFFF) // ٨٪ أبيض — تظليل خفيف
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
object DsFont {
    private fun alex(weight: FontWeight, axis: Int) = Font(
        R.font.alexandria,
        weight = weight,
        variationSettings = FontVariation.Settings(FontVariation.weight(axis))
    )

    val family = FontFamily(
        alex(FontWeight.Normal, 400),
        alex(FontWeight.SemiBold, 600),
        alex(FontWeight.Bold, 700)
    )
}
