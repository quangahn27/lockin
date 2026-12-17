package expo.modules.lockincore

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/**
 * LockActivity: màn khóa (DESIGN 5.6).
 *
 * Viết bằng Kotlin thuần (không dùng React Native) để hiện TỨC THÌ, che kín app bị chặn trước khi
 * người dùng kịp thấy nội dung. Mọi số liệu cần hiển thị được gác cổng gửi kèm lúc mở màn này,
 * nên không phải đọc Sổ hay chờ gì cả.
 *
 * Màn này chạy trong một "task" riêng (taskAffinity trong AndroidManifest.xml), không nằm chung với
 * giao diện chính của LockIn, và không hiện trong danh sách đa nhiệm.
 *
 * 3 nút (DESIGN 5.6): Mở app học ngay · Về màn hình chính · Mở khẩn cấp (ẩn khi hết lượt).
 */
class LockActivity : Activity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    render(intent)
    // Nút Back = "Về màn hình chính" (DESIGN 5.6). Android 13 trở lên dùng cách đăng ký mới.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goHome() }
    }
  }

  /** Màn khóa đang mở mà gác cổng lại khóa thêm lần nữa (app khác, hoặc cùng app): vẽ lại nội dung mới. */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    render(intent)
  }

  // Android 12 trở xuống gọi hàm này khi bấm Back.
  @Deprecated("Chỉ dùng cho Android 12 trở xuống")
  @Suppress("OVERRIDE_DEPRECATION")
  override fun onBackPressed() = goHome()

  private fun render(intent: Intent) {
    try {
      setContentView(buildView(intent))
    } catch (t: Throwable) {
      // Lỗi vẽ màn khóa thì vẫn phải đưa người dùng ra khỏi app bị chặn.
      Log.e(TAG, "Lỗi vẽ màn khóa", t)
      goHome()
    }
  }

  private fun buildView(intent: Intent): View {
    val label = intent.getStringExtra(EXTRA_LABEL) ?: "App này"
    val reason = intent.getStringExtra(EXTRA_REASON)
    val studiedSec = intent.getLongExtra(EXTRA_STUDIED_SEC, 0)
    val targetMin = intent.getIntExtra(EXTRA_TARGET_MIN, 0)
    val debtMin = intent.getIntExtra(EXTRA_DEBT_MIN, 0)
    val limitMin = intent.getIntExtra(EXTRA_LIMIT_MIN, 0)
    val studyPkg = intent.getStringExtra(EXTRA_STUDY_PACKAGE)
    val blockedPkg = intent.getStringExtra(EXTRA_PACKAGE)
    val emergencyLeft = intent.getIntExtra(EXTRA_EMERGENCY_LEFT, 0)
    val emergencyMinutes = intent.getIntExtra(EXTRA_EMERGENCY_MINUTES, 5)

    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.CENTER
      setBackgroundColor(Color.BLACK)
      setPadding(dp(32), dp(48), dp(32), dp(48))
    }

    root.addView(text("🔒", 56f, Color.WHITE))
    root.addView(text("$label đang bị khóa", 20f, Color.WHITE, bold = true, top = 12))

    if (reason == LockDecider.Reason.LIMIT.name) {
      root.addView(text("Đã hết hạn mức $limitMin phút hôm nay", 26f, ORANGE, bold = true, top = 24))
      root.addView(text("Hạn mức sẽ được tính lại từ 00:00 ngày mai.", 15f, GRAY, top = 12))
    } else {
      val missing = LockDecider.missingMin(studiedSec, targetMin)
      root.addView(text("Còn thiếu $missing phút học", 30f, ORANGE, bold = true, top = 24))
      val debt = if (debtMin > 0) " (gồm $debtMin phút nợ)" else ""
      root.addView(
        text("Mục tiêu hôm nay $targetMin phút$debt · đã học ${studiedSec / 60} phút", 15f, GRAY, top = 12),
      )
    }

    // Nút 1: mở app học chính (ẩn nếu chưa chọn app học hoặc app đó đã bị gỡ).
    val launch = studyPkg?.let { packageManager.getLaunchIntentForPackage(it) }
    if (launch != null) {
      root.addView(
        button("Mở app học ngay", ORANGE, Color.BLACK, top = 40) {
          try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
          } catch (t: Throwable) {
            Log.e(TAG, "Không mở được app học", t)
            goHome()
          }
        },
      )
    }
    // Nút 2: về màn hình chính.
    root.addView(button("Về màn hình chính", DARK, Color.WHITE, top = if (launch != null) 12 else 40) { goHome() })

    // Nút 3: mở khẩn cấp (DESIGN 5.6, 5.7). Ẩn khi hết lượt hoặc số lượt mỗi ngày đặt là 0.
    // Màu xám, đặt cuối cùng và cách xa hai nút trên: đây là lối thoát cuối, không phải lựa chọn chính.
    if (blockedPkg != null && emergencyLeft > 0) {
      root.addView(
        button("Mở khẩn cấp $emergencyMinutes phút · còn $emergencyLeft lượt", BLACK_SOFT, GRAY, top = 36) {
          openEmergencyChallenge(blockedPkg)
        },
      )
    }
    return root
  }

  /**
   * Mở màn thử thách (viết bằng React Native) qua đường dẫn lockin://emergency?pkg=<app bị chặn>.
   * Màn đó chậm hơn màn khóa khoảng 0,5–2 giây vì phải khởi động JavaScript (DESIGN 5.6, chấp nhận được).
   * Lỗi thì đưa người dùng về màn hình chính, không để kẹt.
   */
  private fun openEmergencyChallenge(pkg: String) {
    try {
      val uri = Uri.parse("lockin://emergency?pkg=${Uri.encode(pkg)}")
      startActivity(
        Intent(Intent.ACTION_VIEW, uri).setPackage(packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      )
      finish()
    } catch (t: Throwable) {
      Log.e(TAG, "Không mở được màn thử thách", t)
      goHome()
    }
  }

  /** Đưa người dùng về màn hình chính (launcher) rồi đóng màn khóa. */
  private fun goHome() {
    try {
      startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      )
    } catch (t: Throwable) {
      Log.e(TAG, "Không mở được màn hình chính", t)
    }
    finish()
  }

  // ----- Hàm phụ vẽ giao diện -----

  private fun dp(v: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

  private fun text(s: String, sizeSp: Float, color: Int, bold: Boolean = false, top: Int = 0) =
    TextView(this).apply {
      text = s
      textSize = sizeSp
      setTextColor(color)
      gravity = Gravity.CENTER
      if (bold) typeface = Typeface.DEFAULT_BOLD
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
      ).apply { topMargin = dp(top) }
    }

  private fun button(s: String, bg: Int, fg: Int, top: Int, onClick: () -> Unit) =
    text(s, 17f, fg, bold = true, top = top).apply {
      background = GradientDrawable().apply {
        setColor(bg)
        cornerRadius = dp(14).toFloat()
      }
      setPadding(dp(16), dp(16), dp(16), dp(16))
      isClickable = true
      isFocusable = true
      contentDescription = s
      setOnClickListener { onClick() }
    }

  companion object {
    private const val TAG = "LockIn"
    private val ORANGE = Color.parseColor("#FF8A00")
    private val GRAY = Color.parseColor("#9E9E9E")
    private val DARK = Color.parseColor("#222222")
    private val BLACK_SOFT = Color.parseColor("#111111")

    private const val EXTRA_PACKAGE = "lockin.package"
    private const val EXTRA_LABEL = "lockin.label"
    private const val EXTRA_REASON = "lockin.reason"
    private const val EXTRA_STUDIED_SEC = "lockin.studiedSec"
    private const val EXTRA_TARGET_MIN = "lockin.targetMin"
    private const val EXTRA_DEBT_MIN = "lockin.debtMin"
    private const val EXTRA_LIMIT_MIN = "lockin.limitMin"
    private const val EXTRA_STUDY_PACKAGE = "lockin.studyPackage"
    private const val EXTRA_EMERGENCY_LEFT = "lockin.emergencyLeft"
    private const val EXTRA_EMERGENCY_MINUTES = "lockin.emergencyMinutes"

    /** Tạo lệnh mở màn khóa, kèm mọi số liệu cần hiển thị. Gác cổng gọi hàm này. */
    internal fun intentFor(context: Context, check: LockinRepository.GateCheck): Intent =
      Intent(context, LockActivity::class.java).apply {
        // NEW_TASK: bắt buộc khi mở màn hình từ một dịch vụ. NO_ANIMATION: hiện ngay, không trượt vào.
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        putExtra(EXTRA_PACKAGE, check.packageName)
        putExtra(EXTRA_LABEL, check.rule?.label ?: check.packageName)
        putExtra(EXTRA_REASON, check.decision.reason.name)
        putExtra(EXTRA_STUDIED_SEC, check.input.studiedSec)
        putExtra(EXTRA_TARGET_MIN, check.input.targetMin)
        putExtra(EXTRA_DEBT_MIN, check.row.debtMin)
        putExtra(EXTRA_LIMIT_MIN, check.rule?.dailyLimitMin ?: 0)
        putExtra(EXTRA_STUDY_PACKAGE, check.studyPackage)
        putExtra(EXTRA_EMERGENCY_LEFT, check.emergencyLeft)
        putExtra(EXTRA_EMERGENCY_MINUTES, check.emergencyMinutes)
      }
  }
}
