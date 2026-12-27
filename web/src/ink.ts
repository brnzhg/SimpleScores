import type { Stroke } from "./format"

/** Draws strokes on a page [width] pixels wide. Close to the tablet's pen, though not identical. */
export function drawStrokes(context: CanvasRenderingContext2D, strokes: ReadonlyArray<Stroke>, width: number) {
  context.lineCap = "round"
  context.lineJoin = "round"
  for (const { tool, color, width: size, points } of strokes) {
    const at = (i: number) => [points[i * 4]! * width, points[i * 4 + 1]! * width, points[i * 4 + 2]!] as const
    const count = Math.floor(points.length / 4)
    if (count === 0) continue
    context.strokeStyle = color
    const highlighter = tool === "highlighter"
    context.globalAlpha = highlighter ? 0.4 : 1
    const thickness = (pressure: number) => size * width * (highlighter ? 1 : 0.4 + 0.8 * pressure)

    // Curves run between the midpoints of the samples, which smooths the corners at each sample.
    let [x, y, pressure] = at(0)
    context.beginPath()
    context.moveTo(x, y)
    for (let i = 1; i <= count; i++) {
      const [nextX, nextY, nextPressure] = at(Math.min(i, count - 1))
      const [endX, endY] = i < count ? [(x + nextX) / 2, (y + nextY) / 2] : [nextX, nextY]
      context.quadraticCurveTo(x, y, endX, endY)
      // The highlighter is one see-through line; a pen line changes width as it goes.
      if (!highlighter) {
        context.lineWidth = thickness(pressure)
        context.stroke()
        context.beginPath()
        context.moveTo(endX, endY)
      }
      ;[x, y, pressure] = [nextX, nextY, nextPressure]
    }
    if (highlighter) {
      context.lineWidth = thickness(1)
      context.stroke()
    }
  }
  context.globalAlpha = 1
}
