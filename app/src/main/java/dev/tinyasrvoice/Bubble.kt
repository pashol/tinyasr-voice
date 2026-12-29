package dev.tinyasrvoice

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Three soft blobs that swell and wobble with the voice. [level] is in 0..1. */
@Composable
fun Bubble(level: Float, modifier: Modifier = Modifier) {
  val loud by animateFloatAsState(
    level, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow), label = "level")
  var phase by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(Unit) {
    var last = withFrameNanos { it }
    while (true) withFrameNanos { now ->
      // Wobbles faster while speaking.
      phase += (now - last) / 1e9f * (1.2f + 5f * loud.coerceIn(0f, 1f))
      last = now
    }
  }
  val colors = MaterialTheme.colorScheme
  val layers = listOf(
    colors.tertiary.copy(alpha = 0.35f),
    colors.secondary.copy(alpha = 0.45f),
    colors.primary,
  )
  val path = remember { Path() }
  Canvas(modifier) {
    val l = loud.coerceIn(0f, 1.2f)
    val unit = size.minDimension / 2
    layers.forEachIndexed { i, color ->
      // Outer layers react more.
      val spread = (2 - i).toFloat()
      val radius = unit * (0.42f + 0.1f * spread * (0.3f + l) + 0.14f * l)
      val wobble = 0.025f + 0.11f * l
      path.reset()
      val points = 120
      for (p in 0..points) {
        val a = (p % points) * 2 * PI.toFloat() / points
        val r = radius * (1 + wobble * (
          0.6f * sin(3 * a + phase * (1.3f + 0.3f * i) + i * 2f) +
          0.4f * sin(5 * a - phase * (1.7f - 0.2f * i) + i)))
        val x = center.x + r * cos(a)
        val y = center.y + r * sin(a)
        if (p == 0) path.moveTo(x, y) else path.lineTo(x, y)
      }
      path.close()
      drawPath(path, color, style = Fill)
    }
  }
}
