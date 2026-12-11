package ws.karmanov.mycashback.core.ocr

/**
 * One horizontal band of a tall screenshot that the text detector sees on its own.
 *
 * @property top the first pixel row of the tile.
 * @property bottom the row after the last one, so the tile is `bottom - top` rows high.
 * @property ownedTop the start of the band this tile reports lines for: the middle of the overlap
 *   with the tile above, or negative infinity for the first tile.
 * @property ownedBottom the end of that band (exclusive): the middle of the overlap with the tile
 *   below, or positive infinity for the last tile.
 */
data class Tile(
    val top: Int,
    val bottom: Int,
    val ownedTop: Double,
    val ownedBottom: Double,
) {
    val height: Int get() = bottom - top
}

/**
 * Splits a tall screenshot into overlapping tiles, so that a long scrolling capture is not shrunk
 * to an unreadable size before text detection, and decides which tile reports each line.
 */
object VerticalTiling {

    /** A screenshot no taller than this many widths is detected as one tile. */
    const val MAX_SINGLE_TILE_RATIO = 2.5

    /** Tile height, in image widths. */
    const val TILE_HEIGHT_RATIO = 2.0

    /** Overlap of neighbouring tiles, in image widths. */
    const val OVERLAP_RATIO = 0.25

    /**
     * The most tiles a plan has. A screenshot needs a handful (a 1300 × 6000 capture gives 3); an
     * implausibly narrow image (1 × 8,400,000) would otherwise give millions, so its tiles grow taller
     * instead and each is shrunk by the detector.
     */
    const val MAX_TILES = 32

    /**
     * The tiles of a `width × height` image, top to bottom:
     * - the whole image is one tile when `height ≤ 2.5 × width`;
     * - otherwise tiles are `2 × width` rows high (the last one may be shorter, ending at the bottom
     *   of the image) and neighbours overlap by `0.25 × width` rows;
     * - an image so narrow that this would give more than [MAX_TILES] tiles is tiled as if it were
     *   `ceil(height / MAX_TILES)` pixels wide, which keeps the plan within [MAX_TILES] tiles.
     *
     * Each tile owns the rows from the middle of its overlap with the tile above to the middle of its
     * overlap with the tile below; see [owns]. An empty image has no tiles.
     */
    fun plan(width: Int, height: Int): List<Tile> {
        if (width <= 0 || height <= 0) return emptyList()
        if (height <= MAX_SINGLE_TILE_RATIO * width) {
            return listOf(Tile(0, height, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY))
        }
        // Each step is at least `unit` rows, and a tile is taller than a step, so at most MAX_TILES.
        val unit = maxOf(width, ((height + MAX_TILES - 1L) / MAX_TILES).toInt())
        val tileHeight = (TILE_HEIGHT_RATIO * unit).toInt()
        val overlap = (OVERLAP_RATIO * unit).toInt()
        val step = tileHeight - overlap
        val bands = mutableListOf<Pair<Int, Int>>()
        var top = 0
        while (true) {
            val bottom = minOf(top + tileHeight, height)
            bands += top to bottom
            if (bottom == height) break
            top += step
        }
        return bands.mapIndexed { index, (tileTop, tileBottom) ->
            Tile(
                top = tileTop,
                bottom = tileBottom,
                ownedTop = if (index == 0) Double.NEGATIVE_INFINITY else (tileTop + bands[index - 1].second) / 2.0,
                ownedBottom = if (index == bands.lastIndex) Double.POSITIVE_INFINITY else (bands[index + 1].first + tileBottom) / 2.0,
            )
        }
    }

    /**
     * Whether [tile] reports the line at [rect] (whole-image pixels): the tile owns the line's
     * vertical centre. Every line therefore belongs to exactly one tile of a plan, so a line in an
     * overlap, which both tiles detect, is reported once. A line cut by a tile's edge has its centre
     * on the side of the neighbour that holds it whole, as long as it is shorter than the overlap.
     */
    fun owns(tile: Tile, rect: PixelRect): Boolean {
        val centre = (rect.top + rect.bottom) / 2
        return centre >= tile.ownedTop && centre < tile.ownedBottom
    }
}
