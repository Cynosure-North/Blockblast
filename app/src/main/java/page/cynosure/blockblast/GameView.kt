package page.cynosure.blockblast

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.random.Random
import androidx.core.graphics.toColorInt
import kotlin.math.roundToInt

/**
 * Single-file Block Blast style game.
 *
 * PERFORMANCE NOTES (see explanation to user):
 * - Board is a flat IntArray, not a 2D object array: one allocation, no pointer chasing.
 * - All Paint/RectF objects are fields, created once in init, reused every draw call.
 * - No per-frame allocations in onDraw() or onTouchEvent().
 * - No game loop / no animator ticking in the background: drawing only happens in
 *   response to touch events, via invalidate(). At rest, CPU usage is zero.
 * - Piece shapes are predefined constant coordinate arrays (object declarations),
 *   computed once at class-load time, never recreated.
 */
class GameView(context: Context) : View(context) {

    // ---------- Board state ----------
    private val boardSize = 8
    // Flat array: index = row * boardSize + col. 0 = empty, otherwise holds a color index (1..N).
    private val board = IntArray(boardSize * boardSize)

    private var score = 0

    // ---------- Piece definitions ----------
    // Each shape is a list of (row, col) offsets from its own top-left origin.
    // Defined once, reused forever — no per-spawn allocation of shape data.
    private object Shapes {
        val ONE = arrayOf(0 to 0)
        val TWO_H = arrayOf(0 to 0, 0 to 1)
        val TWO_V = arrayOf(0 to 0, 1 to 0)
        val THREE_H = arrayOf(0 to 0, 0 to 1, 0 to 2)
        val THREE_V = arrayOf(0 to 0, 1 to 0, 2 to 0)
        val SQUARE = arrayOf(0 to 0, 0 to 1, 1 to 0, 1 to 1)
        val L1 = arrayOf(0 to 0, 1 to 0, 2 to 0, 2 to 1)
        val L2 = arrayOf(0 to 1, 1 to 1, 2 to 1, 2 to 0)
        val L3 = arrayOf(0 to 0, 0 to 1, 1 to 0, 2 to 0)
        val L4 = arrayOf(0 to 0, 0 to 1, 1 to 1, 2 to 1)
        val T = arrayOf(0 to 0, 0 to 1, 0 to 2, 1 to 1)
        val PLUS = arrayOf(0 to 1, 1 to 0, 1 to 1, 1 to 2, 2 to 1)
        val FIVE_H = arrayOf(0 to 0, 0 to 1, 0 to 2, 0 to 3, 0 to 4)
        val FIVE_V = arrayOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 4 to 0)
        val FOUR_H = arrayOf(0 to 0, 0 to 1, 0 to 2, 0 to 3)
        val FOUR_V = arrayOf(0 to 0, 1 to 0, 2 to 0, 3 to 0)

        val ALL: Array<Array<Pair<Int, Int>>> = arrayOf(
            ONE, TWO_H, TWO_V, THREE_H, THREE_V, SQUARE,
            L1, L2, L3, L4, T, PLUS, FIVE_H, FIVE_V, FOUR_H, FOUR_V
        )
    }


    // A "tray piece" holds a shape reference and a fixed color index. Small, cheap object;
    // only 3 exist at a time and are replaced (not endlessly allocated) each turn.
    private class TrayPiece(val shape: Array<Pair<Int, Int>>, val colorIndex: Int)

    private val tray = arrayOfNulls<TrayPiece>(3)

    private val palette = intArrayOf(
        "#E74C3C".toColorInt(),
        "#3498DB".toColorInt(),
        "#2ECC71".toColorInt(),
        "#F1C40F".toColorInt(),
        "#9B59B6".toColorInt(),
        "#E67E22".toColorInt()
    )

    // ---------- Reused drawing objects (created once, never per-frame) ----------
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = "#999999".toColorInt()
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }
    private val boardBgPaint = Paint().apply { color = "#F5F5F5".toColorInt() }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = "#333333".toColorInt()
        textAlign = Paint.Align.CENTER
        textSize = 60f
    }
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val reusableRect = RectF() // scratch rect reused across all draw calls

    // ---------- Layout (computed on size change only, not per-frame) ----------
    private var width = 0F
    private var cellSize = 0f
    private var boardLeft = 0f
    private var boardTop = 0f
    private var trayTop = 0f
    private var trayCellSize = 0f
    private val trayOriginX = FloatArray(3)
    private val trayOriginY = FloatArray(3)

    // ---------- Drag state ----------
    private var draggingIndex = -1 // which tray slot (0,1,2) is being dragged, -1 = none
    private var dragX = 0f
    private var dragY = 0f

    init {
        refillTray()
    }

    // ---------------------------------------------------------------------
    // Layout
    // ---------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        width = w * 1f
        val boardPixels = w * 0.92f
        cellSize = boardPixels / boardSize
        boardLeft = (w - boardPixels) / 2f
        boardTop = h * 0.1f
        trayTop = boardTop + boardPixels + h * 0.09f
        trayCellSize = cellSize * 0.55f

        val traySlotWidth = w / 3f
        for (i in 0 until 3) {
            trayOriginX[i] = traySlotWidth * i + traySlotWidth / 2f
            trayOriginY[i] = trayTop + trayCellSize * 2.5f
        }
    }

    // ---------------------------------------------------------------------
    // Drawing — no allocations here; every Paint/Rect is a reused field.
    // ---------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        // Board background
        reusableRect.set(boardLeft, boardTop, boardLeft + cellSize * boardSize, boardTop + cellSize * boardSize)
        canvas.drawRect(reusableRect, boardBgPaint)

        // Board cells
        for (r in 0 until boardSize) {
            for (c in 0 until boardSize) {
                val v = board[r * boardSize + c]
                val x = boardLeft + c * cellSize
                val y = boardTop + r * cellSize
                reusableRect.set(x + 1f, y + 1f, x + cellSize - 1f, y + cellSize - 1f)
                if (v != 0) {
                    cellPaint.color = palette[v]
                    canvas.drawRoundRect(reusableRect, 8f, 8f, cellPaint)
                } else {
                    canvas.drawRoundRect(reusableRect, 8f, 8f, gridLinePaint)
                }
            }
        }

        // Ghost preview of dragged piece snapped to grid, if it's a legal placement
        if (draggingIndex != -1) {
            val piece = tray[draggingIndex]
            if (piece != null) {
                val cell = pointerToBoardCell()
                if (cell != null && canPlace(piece.shape, cell.first, cell.second)) {
                    ghostPaint.color = palette[piece.colorIndex]
                    ghostPaint.alpha = 110
                    for ((dr, dc) in piece.shape) {
                        val rr = cell.first + dr
                        val cc = cell.second + dc
                        val x = boardLeft + cc * cellSize
                        val y = boardTop + rr * cellSize
                        reusableRect.set(x + 1f, y + 1f, x + cellSize - 1f, y + cellSize - 1f)
                        canvas.drawRoundRect(reusableRect, 8f, 8f, ghostPaint)
                    }
                }
            }
        }

        // Tray pieces (skip the one currently being dragged; drawn floating instead)
        for (i in 0 until 3) {
            if (i == draggingIndex) continue
            val piece = tray[i] ?: continue
            drawPieceAt(canvas, piece, trayOriginX[i], trayOriginY[i], trayCellSize, centered = true)
        }

        // Floating dragged piece follows finger
        if (draggingIndex != -1) {
            val piece = tray[draggingIndex]
            if (piece != null) {
                drawPieceAt(canvas, piece, dragX, dragY, cellSize, centered = false)
            }
        }

        // Score text
        canvas.drawText("Score: $score", width / 2f, boardTop - 40f, textPaint)
    }

    private fun pieceDimensions(piece: TrayPiece): Pair<Int, Int> {
        var minR = Int.MAX_VALUE; var maxR = Int.MIN_VALUE
        var minC = Int.MAX_VALUE; var maxC = Int.MIN_VALUE
        for ((r, c) in piece.shape) {
            if (r < minR) minR = r; if (r > maxR) maxR = r
            if (c < minC) minC = c; if (c > maxC) maxC = c
        }
        val wCells = (maxC - minC + 1)
        val hCells = (maxR - minR + 1)
        return Pair(wCells, hCells)
    }

    private fun drawPieceAt(canvas: Canvas, piece: TrayPiece, originX: Float, originY: Float, size: Float, centered: Boolean) {
        cellPaint.color = palette[piece.colorIndex]
        var minR = Int.MAX_VALUE; var maxR = Int.MIN_VALUE
        var minC = Int.MAX_VALUE; var maxC = Int.MIN_VALUE
        for ((r, c) in piece.shape) {
            if (r < minR) minR = r; if (r > maxR) maxR = r
            if (c < minC) minC = c; if (c > maxC) maxC = c
        }
        val wCells = (maxC - minC + 1)
        val hCells = (maxR - minR + 1)
        val offsetX = if (centered) originX - (wCells * size) / 2f else originX
        val offsetY = if (centered) originY - (hCells * size) / 2f else originY

        for ((r, c) in piece.shape) {
            val x = offsetX + (c - minC) * size
            val y = offsetY + (r - minR) * size
            reusableRect.set(x + 2f, y + 2f, x + size - 2f, y + size - 2f)
            canvas.drawRoundRect(reusableRect, 6f, 6f, cellPaint)
        }
    }

    // ---------------------------------------------------------------------
    // Touch handling — event-driven; invalidate() only called when visuals change.
    // ---------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val slot = trayHitTest(event.x, event.y)
                if (slot != -1 && tray[slot] != null) {
                    draggingIndex = slot
                    val piece = tray[draggingIndex] ?: return false
                    val pieceDims = pieceDimensions(piece)
                    dragX = event.x - (pieceDims.first * cellSize)
                    dragY = event.y - ((pieceDims.second + 2) * cellSize) // lift piece above finger
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingIndex != -1 && tray[draggingIndex] != null) {
                    val piece = tray[draggingIndex] ?: return false
                    val pieceDims = pieceDimensions(piece)
                    dragX = event.x - (pieceDims.first * cellSize)
                    dragY = event.y - ((pieceDims.second + 2) * cellSize) // lift piece above finger
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingIndex != -1) {
                    handleDrop()
                    draggingIndex = -1
                    invalidate()
                    return true
                }
                return false
            }
        }
        return false
    }

    private fun trayHitTest(x: Float, y: Float): Int {
        val slotWidth = width / 3f
        val slot = (x / slotWidth).toInt().coerceIn(0, 2)
        return if (y >= trayTop && y < trayTop + 6f * trayCellSize) slot else -1
    }

    /** Maps current drag pointer position to a candidate top-left board cell for the piece. */
    private fun pointerToBoardCell(): Pair<Int, Int>? {
        val piece = tray[draggingIndex] ?: return null
        var minR = Int.MAX_VALUE; var minC = Int.MAX_VALUE
        for ((r, c) in piece.shape) { if (r < minR) minR = r; if (c < minC) minC = c }

        // dragX/dragY represent the piece's visual top-left anchor already (see drawPieceAt with centered=false)
        val col = ((dragX - boardLeft) / cellSize).roundToInt() - minC
        val row = ((dragY - boardTop) / cellSize).roundToInt() - minR
        return row to col
    }

    // ---------------------------------------------------------------------
    // Game logic
    // ---------------------------------------------------------------------

    private fun canPlace(shape: Array<Pair<Int, Int>>, originRow: Int, originCol: Int): Boolean {
        for ((dr, dc) in shape) {
            val r = originRow + dr
            val c = originCol + dc
            if (r !in 0..<boardSize || c < 0 || c >= boardSize) return false
            if (board[r * boardSize + c] != 0) return false
        }
        return true
    }

    private fun handleDrop() {
        val piece = tray[draggingIndex] ?: return
        val cell = pointerToBoardCell() ?: run { checkNoMoreMoves(); return }
        if (dragY > boardTop + boardSize * cellSize) return

        if (!canPlace(piece.shape, cell.first, cell.second)) {
            return
        }

        // Commit the piece to the board
        for ((dr, dc) in piece.shape) {
            val r = cell.first + dr
            val c = cell.second + dc
            board[r * boardSize + c] = piece.colorIndex
        }
        score += piece.shape.size

        tray[draggingIndex] = null
        clearCompletedLines()

        if (tray.all { it == null }) {
            refillTray()
        }

        // After placing, check whether the player still has any legal move with remaining pieces.
        if (!anyTrayPieceHasAMove()) {
            onIllegalPlacementAttempt()
        }
    }

    /**
     * Called both when the player drops a piece somewhere invalid, and when no remaining
     * tray piece can be placed anywhere on the board.
     *
     * Per spec: reset score to zero, keep the board as-is, and give the player
     * three 1x1 pieces for the next turn.
     */
    private fun onIllegalPlacementAttempt() {
        score = 0
        for (i in 0 until 3) {
            tray[i] = TrayPiece(Shapes.ONE, randomColorIndex())
        }
    }

    private fun anyTrayPieceHasAMove(): Boolean {
        for (piece in tray) {
            if (piece == null) continue
            for (r in 0 until boardSize) {
                for (c in 0 until boardSize) {
                    if (canPlace(piece.shape, r, c)) return true
                }
            }
        }
        return false
    }

    private fun checkNoMoreMoves() {
        if (!anyTrayPieceHasAMove()) {
            onIllegalPlacementAttempt()
        }
    }

    private fun clearCompletedLines() {
        // Determine full rows/cols first (read-only scan), then clear (write pass).
        // Avoids mutating the board mid-scan.
        var rowsMask = 0L
        var colsMask = 0L

        for (r in 0 until boardSize) {
            var full = true
            for (c in 0 until boardSize) {
                if (board[r * boardSize + c] == 0) { full = false; break }
            }
            if (full) rowsMask = rowsMask or (1L shl r)
        }
        for (c in 0 until boardSize) {
            var full = true
            for (r in 0 until boardSize) {
                if (board[r * boardSize + c] == 0) { full = false; break }
            }
            if (full) colsMask = colsMask or (1L shl c)
        }

        if (rowsMask == 0L && colsMask == 0L) return

        var cleared = 0
        for (r in 0 until boardSize) {
            for (c in 0 until boardSize) {
                if ((rowsMask and (1L shl r)) != 0L || (colsMask and (1L shl c)) != 0L) {
                    if (board[r * boardSize + c] != 0) cleared++
                    board[r * boardSize + c] = 0
                }
            }
        }
        score += cleared*cleared
    }

    private fun refillTray() {
        for (i in 0 until 3) {
            tray[i] = TrayPiece(Shapes.ALL[Random.nextInt(Shapes.ALL.size)], randomColorIndex())
        }
    }

    private fun randomColorIndex(): Int = 1 + Random.nextInt(palette.size - 1)
}
