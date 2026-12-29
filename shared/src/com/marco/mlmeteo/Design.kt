package com.marco.mlmeteo

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Le uniche grandezze di testo dell'app (i gradi giganti a parte). Niente sotto i 12: non si legge. */
object TextSize {
    val xs = 12.sp
    val s = 14.sp
    val m = 16.sp
    val l = 18.sp
    val xl = 24.sp
    val xxl = 32.sp
}

/** Gli unici arrotondamenti dell'app: dettagli, etichette, pannelli interni e riquadri grandi. */
object Round {
    val xs = RoundedCornerShape(8.dp)
    val s = RoundedCornerShape(12.dp)
    val m = RoundedCornerShape(20.dp)
    val l = RoundedCornerShape(28.dp)
}
