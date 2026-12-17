package com.daegu.trafficalert.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daegu.trafficalert.domain.TrafficGrade

/**
 * T-800 엔도스켈레톤 & 적색/청록 HUD 전용 토큰 (설계서 8장 엄수)
 * 금지: 아이보리·파스텔·둥근 카드·장식용 상시 애니메이션
 */
object T800Colors {
    val BgPrimary = Color(0xFF0B0E13)
    val BgPanel = Color(0xFF121720)
    val BgOverlay = Color(0xCC0B0E13) // 80% 어두운 오버레이 (이미지 위 가독성 분리)
    val BorderMetal = Color(0xFF3A4352)
    val HudCyan = Color(0xFF00C2D1)     // 평소 정보·정상·해소
    val HudAmber = Color(0xFFFFB020)    // 주의 (+5~9분) / 신선도 경고
    val HudWarning = Color(0xFFFF5A1F)  // 경고 (+10~19분)
    val HudDanger = Color(0xFFE10600)   // T-800 적색 광학 센서·위험·통제
    val TextPrimary = Color(0xFFF2F5F8)
    val TextMuted = Color(0xFF8B95A5)

    fun colorForGrade(grade: TrafficGrade): Color = when (grade) {
        TrafficGrade.NORMAL -> HudCyan
        TrafficGrade.CAUTION -> HudAmber
        TrafficGrade.WARNING -> HudWarning
        TrafficGrade.DANGER -> HudDanger
    }
}

private val T800DarkScheme = darkColorScheme(
    primary = T800Colors.HudCyan,
    secondary = T800Colors.HudDanger,
    background = T800Colors.BgPrimary,
    surface = T800Colors.BgPanel,
    onPrimary = T800Colors.BgPrimary,
    onBackground = T800Colors.TextPrimary,
    onSurface = T800Colors.TextPrimary,
    error = T800Colors.HudDanger,
)

val T800Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 52.sp,
        color = T800Colors.TextPrimary,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = T800Colors.TextPrimary,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = T800Colors.TextPrimary,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        letterSpacing = 0.8.sp,
        color = T800Colors.TextMuted,
    ),
    // 접근성 하한선: 지도/대시보드 보조 정보는 12sp 미만으로 떨어지지 않게 한다 (WCAG/안드로이드 권장)
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        letterSpacing = 0.4.sp,
        color = T800Colors.TextMuted,
    ),
)

@Composable
fun T800Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = T800DarkScheme,
        typography = T800Typography,
        content = content,
    )
}

/**
 * 각진 0dp 금속 테두리 + L자 코너 브래킷 HUD 패널
 */
@Composable
fun T800HudPanel(
    modifier: Modifier = Modifier,
    accentColor: Color = T800Colors.HudCyan,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .background(T800Colors.BgPanel, RectangleShape)
            .border(BorderStroke(1.dp, T800Colors.BorderMetal), RectangleShape),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val len = 10.dp.toPx()
            val stroke = 2.dp.toPx()
            val w = size.width
            val h = size.height
            // 좌상단 브래킷
            drawLine(accentColor, Offset(0f, 0f), Offset(len, 0f), stroke)
            drawLine(accentColor, Offset(0f, 0f), Offset(0f, len), stroke)
            // 우상단 브래킷
            drawLine(accentColor, Offset(w - len, 0f), Offset(w, 0f), stroke)
            drawLine(accentColor, Offset(w, 0f), Offset(w, len), stroke)
            // 좌하단 브래킷
            drawLine(accentColor, Offset(0f, h), Offset(len, h), stroke)
            drawLine(accentColor, Offset(0f, h - len), Offset(0f, h), stroke)
            // 우하단 브래킷
            drawLine(accentColor, Offset(w - len, h), Offset(w, h), stroke)
            drawLine(accentColor, Offset(w, h - len), Offset(w, h), stroke)
        }
        Box(modifier = Modifier.padding(14.dp), content = content)
    }
}

/**
 * HUD 칩 버튼(접근성 보정본).
 * - 최소 48dp 터치 영역(안드로이드 접근성 권장 최소 터치 타깃) 보장
 * - 스크린리더가 "버튼"으로 읽히도록 Role.Button 시맨틱 부여
 * - 글자 크기 하한 12sp
 * 기존 화면에서 Text + Modifier.clickable 로 만들던 칩/토글 버튼을 이 헬퍼로 교체할 때 사용한다.
 */
@Composable
fun HudChipButton(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 12.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    color: Color = T800Colors.TextPrimary,
    background: Color = T800Colors.BgPrimary,
    borderColor: Color = T800Colors.BorderMetal,
    shape: Shape = RectangleShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
    onClick: () -> Unit,
) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .background(background)
            .border(1.dp, borderColor, shape)
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(contentPadding),
    )
}
