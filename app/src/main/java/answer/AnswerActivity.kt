
package com.aistudy.aistudy.answer

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.aistudy.aistudy.BuildConfig
import com.aistudy.aistudy.R
import com.aistudy.aistudy.ask.GeminiClient
import com.aistudy.aistudy.database.AppDatabase
import com.aistudy.aistudy.database.ProfileDao
import com.aistudy.aistudy.database.QuestionAnswer
import com.aistudy.aistudy.database.QuestionAnswerDao
import com.aistudy.aistudy.quiz.QuizActivity
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class AnswerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_QA_ID = "qa_id"

        private const val XP_REVIEW = 10

        private const val KEY_SIMPLIFY = "simplify"
        private const val KEY_ALTERNATIVE = "alternative"
        private const val KEY_CONCEPTS = "concepts"
        private const val KEY_MISTAKES = "mistakes"
        private const val KEY_FOLLOWUPS = "followUps"

        private fun isSameDay(a: Long, b: Long): Boolean {
            val ca = Calendar.getInstance().apply {
                timeInMillis = a
            }

            val cb = Calendar.getInstance().apply {
                timeInMillis = b
            }

            return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
                    ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
        }
    }

    private var qaDao: QuestionAnswerDao? = null
    private lateinit var profileDao: ProfileDao
    private var qa: QuestionAnswer? = null
    private var executor: ExecutorService? = null

    private lateinit var tvDifficulty: TextView
    private lateinit var btnSimplify: TextView
    private lateinit var btnAlternative: TextView
    private lateinit var btnConcepts: TextView
    private lateinit var btnMistakes: TextView
    private lateinit var btnFollowups: TextView
    private lateinit var tvExtras: TextView
    private lateinit var progressExtras: ProgressBar
    private lateinit var btnMarkReviewed: MaterialButton

    private var activeExtraKey: String? = null
    private var extrasLoading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContentView(R.layout.activity_answer)

        ViewCompat.setOnApplyWindowInsetsListener(
            findViewById(android.R.id.content)
        ) { view, insets ->

            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
            )

            view.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom
            )

            insets
        }

        val qaId = intent.getLongExtra(EXTRA_QA_ID, -1L)

        if (qaId == -1L) {
            Toast.makeText(
                this,
                R.string.answer_not_found,
                Toast.LENGTH_SHORT
            ).show()

            finish()
            return
        }

        val db = AppDatabase.getInstance(this)

        val dao = db.questionAnswerDao()
        qaDao = dao
        profileDao = db.profileDao()

        val item = dao.getById(qaId)

        if (item == null) {
            Toast.makeText(
                this,
                R.string.answer_not_found,
                Toast.LENGTH_SHORT
            ).show()

            finish()
            return
        }

        qa = item
        executor = Executors.newSingleThreadExecutor()

        // Ánh xạ View
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        val tvSubject = findViewById<TextView>(R.id.tv_subject)
        val tvQuestion = findViewById<TextView>(R.id.tv_question)
        val layoutSteps = findViewById<LinearLayout>(R.id.layout_steps)
        val tvFinalAnswer = findViewById<TextView>(R.id.tv_final_answer)

        tvDifficulty = findViewById(R.id.tv_difficulty)

        btnSimplify = findViewById(R.id.btn_simplify)
        btnAlternative = findViewById(R.id.btn_alternative)
        btnConcepts = findViewById(R.id.btn_concepts)
        btnMistakes = findViewById(R.id.btn_mistakes)
        btnFollowups = findViewById(R.id.btn_followups)

        tvExtras = findViewById(R.id.tv_extras)
        progressExtras = findViewById(R.id.progress_extras)

        btnMarkReviewed = findViewById(R.id.btn_mark_reviewed)

        val btnPractice = findViewById<MaterialButton>(
            R.id.btn_practice
        )

        // Nút quay lại
        btnBack.setOnClickListener {
            finish()
        }

        // Hiển thị thông tin câu hỏi
        tvSubject.text = subjectLabel(item.subject)
        tvQuestion.text = item.question
        tvFinalAnswer.text = item.finalAnswer
        tvDifficulty.text = difficultyLabel(item.difficulty)

        // Mở QuizActivity theo môn học của câu hỏi hiện tại
        btnPractice.text = getString(
            R.string.quiz_practice_on,
            subjectLabel(item.subject)
        )

        btnPractice.setOnClickListener {
            val quizIntent = Intent(
                this,
                QuizActivity::class.java
            ).apply {
                putExtra(
                    QuizActivity.EXTRA_SUBJECT,
                    item.subject
                )
            }

            startActivity(quizIntent)
        }

        // Hiển thị hình ảnh câu hỏi nếu có
        val layoutAnswerImage = findViewById<LinearLayout>(
            R.id.layout_answer_image
        )

        val imgAnswer = findViewById<ImageView>(
            R.id.img_answer
        )

        val imagePath = item.imagePath

        if (!imagePath.isNullOrEmpty()) {
            val imageFile = File(imagePath)

            if (imageFile.exists()) {
                val bitmap = BitmapFactory.decodeFile(
                    imageFile.absolutePath
                )

                if (bitmap != null) {
                    imgAnswer.setImageBitmap(bitmap)
                    layoutAnswerImage.visibility = View.VISIBLE
                }
            }
        }

        // Hiển thị các bước giải
        try {
            val steps = JSONArray(item.steps)

            for (i in 0 until steps.length()) {
                val step = steps.getJSONObject(i)

                addStepView(
                    layoutSteps,
                    i + 1,
                    step
                )
            }

        } catch (e: Exception) {
            val error = TextView(this)

            error.text = item.steps
            error.setTextColor(
                getColor(R.color.auth_foreground)
            )

            layoutSteps.addView(error)
        }

        // Các chức năng hỗ trợ học tập
        btnSimplify.setOnClickListener {
            onExtraAction(KEY_SIMPLIFY)
        }

        btnAlternative.setOnClickListener {
            onExtraAction(KEY_ALTERNATIVE)
        }

        btnConcepts.setOnClickListener {
            onExtraAction(KEY_CONCEPTS)
        }

        btnMistakes.setOnClickListener {
            onExtraAction(KEY_MISTAKES)
        }

        btnFollowups.setOnClickListener {
            onExtraAction(KEY_FOLLOWUPS)
        }

        // Đánh dấu đã ôn tập
        btnMarkReviewed.setOnClickListener {
            markReviewed()
        }

        refreshReviewButton()
        maybeAutoReview()
    }

    // Tự động ghi nhận ôn tập khi mở đáp án
    private fun maybeAutoReview() {
        val item = qa ?: return

        val now = System.currentTimeMillis()

        if (
            item.reviewedAt != 0L &&
            isSameDay(item.reviewedAt, now)
        ) {
            return
        }

        markReviewed()
    }

    // Đánh dấu câu hỏi đã được ôn tập
    private fun markReviewed() {
        val item = qa ?: return

        val now = System.currentTimeMillis()

        if (
            item.reviewedAt != 0L &&
            isSameDay(item.reviewedAt, now)
        ) {
            refreshReviewButton()
            return
        }

        item.reviewedAt = now

        qaDao?.updateReviewedAt(
            item.id,
            now
        )

        val profile = profileDao.getByUserId(item.userId)

        if (profile != null) {
            profile.xp += XP_REVIEW

            profileDao.update(profile)

            Toast.makeText(
                this,
                R.string.answer_review_xp_toast,
                Toast.LENGTH_SHORT
            ).show()
        }

        refreshReviewButton()
    }

    // Cập nhật trạng thái nút ôn tập
    private fun refreshReviewButton() {
        val item = qa ?: return

        val now = System.currentTimeMillis()

        val doneToday =
            item.reviewedAt != 0L &&
                    isSameDay(item.reviewedAt, now)

        btnMarkReviewed.isEnabled = !doneToday

        btnMarkReviewed.setText(
            if (doneToday) {
                R.string.answer_reviewed
            } else {
                R.string.answer_mark_reviewed
            }
        )
    }

    // Xử lý các chức năng hỗ trợ học tập
    private fun onExtraAction(key: String) {
        if (extrasLoading) return

        activeExtraKey = key
        styleExtraButtons()

        val cached = readExtraField(key)

        if (!cached.isNullOrEmpty()) {
            tvExtras.text = cached
            return
        }

        loadExtras(key)
    }

    // Gọi Gemini để tạo nội dung hỗ trợ học tập
    private fun loadExtras(focusKey: String) {

        if (
            TextUtils.isEmpty(BuildConfig.GEMINI_API_KEY) ||
            BuildConfig.GEMINI_API_KEY == "YOUR_KEY_HERE"
        ) {
            Toast.makeText(
                this,
                R.string.ask_no_api_key,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        val item = qa ?: return

        extrasLoading = true

        progressExtras.visibility = View.VISIBLE
        tvExtras.setText(R.string.answer_extras_loading)

        val prompt = buildExtrasPrompt(item)

        executor?.execute {

            try {
                val raw = GeminiClient.ask(
                    BuildConfig.GEMINI_API_KEY,
                    prompt
                )

                val jsonText = extractJson(raw)
                val extras = JSONObject(jsonText)

                val payload = extras.toString()

                item.extrasJson = payload

                qaDao?.updateExtras(
                    item.id,
                    payload
                )

                runOnUiThread {

                    extrasLoading = false

                    progressExtras.visibility = View.GONE

                    val result = formatExtra(
                        extras,
                        focusKey
                    )

                    if (result.isNullOrEmpty()) {
                        tvExtras.setText(
                            R.string.answer_extras_error
                        )
                    } else {
                        tvExtras.text = result
                    }
                }

            } catch (e: Exception) {

                runOnUiThread {

                    extrasLoading = false

                    progressExtras.visibility = View.GONE

                    tvExtras.setText(
                        R.string.answer_extras_error
                    )

                    Toast.makeText(
                        this,
                        R.string.answer_extras_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    // Đọc nội dung đã lưu trong database
    private fun readExtraField(key: String): String? {

        val extrasJson = qa?.extrasJson

        if (extrasJson.isNullOrEmpty()) {
            return null
        }

        return try {
            formatExtra(
                JSONObject(extrasJson),
                key
            )
        } catch (e: Exception) {
            null
        }
    }

    // Chuyển dữ liệu JSON thành văn bản
    private fun formatExtra(
        extras: JSONObject,
        key: String
    ): String? {

        return try {

            val value = extras.opt(key)

            if (
                value == null ||
                JSONObject.NULL == value
            ) {
                return null
            }

            if (value is JSONArray) {

                val result = StringBuilder()

                for (i in 0 until value.length()) {

                    if (i > 0) {
                        result.append("\n\n")
                    }

                    result.append("• ")
                        .append(value.getString(i))
                }

                return result.toString()
            }

            value.toString()

        } catch (e: Exception) {
            null
        }
    }

    // Tạo prompt gửi Gemini
    private fun buildExtrasPrompt(
        item: QuestionAnswer
    ): String {

        return """
            You are AI Study Mentor.

            Given this solved question, return ONLY valid JSON.
            Do not include Markdown or additional explanations.

            {
                "simplify": "simpler explanation in English",
                "alternative": "another way to solve in English",
                "concepts": [
                    "key concept 1",
                    "key concept 2"
                ],
                "mistakes": [
                    "common mistake 1",
                    "common mistake 2"
                ],
                "followUps": [
                    "follow-up question 1",
                    "follow-up question 2"
                ]
            }

            Subject: ${item.subject}
            Difficulty: ${item.difficulty ?: "medium"}
            Question: ${item.question}
            Final answer: ${item.finalAnswer}
            Steps JSON: ${item.steps}
        """.trimIndent()
    }

    // Cập nhật giao diện các nút chức năng
    private fun styleExtraButtons() {

        styleAction(
            btnSimplify,
            KEY_SIMPLIFY == activeExtraKey
        )

        styleAction(
            btnAlternative,
            KEY_ALTERNATIVE == activeExtraKey
        )

        styleAction(
            btnConcepts,
            KEY_CONCEPTS == activeExtraKey
        )

        styleAction(
            btnMistakes,
            KEY_MISTAKES == activeExtraKey
        )

        styleAction(
            btnFollowups,
            KEY_FOLLOWUPS == activeExtraKey
        )
    }

    private fun styleAction(
        btn: TextView,
        active: Boolean
    ) {

        if (active) {

            btn.setBackgroundResource(
                R.drawable.bg_answer_action_active
            )

            btn.setTextColor(
                ContextCompat.getColor(
                    this,
                    R.color.auth_primary_foreground
                )
            )

        } else {

            btn.setBackgroundResource(
                R.drawable.bg_answer_action
            )

            btn.setTextColor(
                ContextCompat.getColor(
                    this,
                    R.color.auth_foreground
                )
            )
        }
    }

    // Tạo giao diện cho từng bước giải
    private fun addStepView(
        parent: LinearLayout,
        number: Int,
        step: JSONObject
    ) {

        val density = resources.displayMetrics.density

        // Số thứ tự bước
        val stepNumber = TextView(this)

        stepNumber.text = number.toString()
        stepNumber.gravity = Gravity.CENTER

        stepNumber.setTextColor(
            getColor(R.color.auth_primary_foreground)
        )

        stepNumber.setBackgroundColor(
            getColor(R.color.auth_brand)
        )

        val size = (24 * density).toInt()

        val numberParams = LinearLayout.LayoutParams(
            size,
            size
        )

        numberParams.setMargins(
            0,
            0,
            (12 * density).toInt(),
            0
        )

        stepNumber.layoutParams = numberParams

        // Nội dung bước giải
        val content = LinearLayout(this)

        content.orientation = LinearLayout.VERTICAL

        val contentParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

        contentParams.bottomMargin =
            (16 * density).toInt()

        content.layoutParams = contentParams

        // Tiêu đề bước
        val title = step.optString("title", "")

        if (title.isNotEmpty()) {

            val tvTitle = TextView(this)

            tvTitle.text = title

            tvTitle.setTextColor(
                getColor(R.color.auth_foreground)
            )

            tvTitle.textSize = 14f

            tvTitle.setTypeface(
                null,
                Typeface.BOLD
            )

            content.addView(tvTitle)
        }

        // Nội dung giải thích
        val body = step.optString("body", "")

        val tvBody = TextView(this)

        tvBody.text = body

        tvBody.setTextColor(
            getColor(R.color.auth_foreground)
        )

        tvBody.textSize = 14f

        content.addView(tvBody)

        // Biểu thức toán học hoặc code
        val expr = step.optString("expr", "")

        if (expr.isNotEmpty()) {

            val tvExpr = TextView(this)

            tvExpr.text = expr

            tvExpr.setTextColor(
                getColor(R.color.auth_foreground)
            )

            tvExpr.textSize = 14f

            tvExpr.setTypeface(
                Typeface.MONOSPACE,
                Typeface.NORMAL
            )

            tvExpr.setPadding(
                12,
                8,
                12,
                8
            )

            tvExpr.setBackgroundColor(
                getColor(R.color.auth_surface)
            )

            val exprParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            exprParams.topMargin =
                (8 * density).toInt()

            tvExpr.layoutParams = exprParams

            content.addView(tvExpr)
        }

        // Ghép số thứ tự và nội dung
        val row = LinearLayout(this)

        row.orientation = LinearLayout.HORIZONTAL

        row.addView(stepNumber)
        row.addView(content)

        parent.addView(row)
    }

    // Chuyển mã môn học thành tên hiển thị
    private fun subjectLabel(subject: String?): String {

        return when (subject) {

            "math" ->
                getString(R.string.subject_math)

            "science" ->
                getString(R.string.subject_science)

            "code" ->
                getString(R.string.subject_code)

            "history" ->
                getString(R.string.subject_history)

            "language" ->
                getString(R.string.subject_language)

            else ->
                getString(R.string.subject_other)
        }
    }

    // Chuyển độ khó thành nội dung hiển thị
    private fun difficultyLabel(
        difficulty: String?
    ): String {

        return when (difficulty) {

            "easy" ->
                getString(R.string.answer_difficulty_easy)

            "hard" ->
                getString(R.string.answer_difficulty_hard)

            else ->
                getString(R.string.answer_difficulty_medium)
        }
    }

    // Tách JSON khỏi nội dung Gemini trả về
    private fun extractJson(raw: String): String {

        val text = raw.trim()

        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')

        if (start >= 0 && end > start) {
            return text.substring(
                start,
                end + 1
            )
        }

        return text
    }

    override fun onDestroy() {
        executor?.shutdown()
        super.onDestroy()
    }
}
