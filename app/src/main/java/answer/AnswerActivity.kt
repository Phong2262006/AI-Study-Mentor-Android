
package com.aistudy.aistudy.answer

import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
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

        qaDao = db.questionAnswerDao()
        profileDao = db.profileDao()

        val item = qaDao?.getById(qaId)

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

        initializeViews()
        setupListeners()

        refreshReviewButton()
        maybeAutoReview()
    }

    // --------------------------------------------------
    // INITIALIZATION
    // --------------------------------------------------

    private fun initializeViews() {

        val btnBack = findViewById<ImageButton>(R.id.btn_back)

        val tvSubject = findViewById<TextView>(R.id.tv_subject)
        val tvQuestion = findViewById<TextView>(R.id.tv_question)
        val tvDifficulty = findViewById<TextView>(R.id.tv_difficulty)
        val tvFinalAnswer = findViewById<TextView>(R.id.tv_final_answer)

        val layoutSteps = findViewById<LinearLayout>(R.id.layout_steps)

        val layoutAnswerImage =
            findViewById<LinearLayout>(R.id.layout_answer_image)

        val imgAnswer =
            findViewById<ImageView>(R.id.img_answer)

        btnSimplify = findViewById(R.id.btn_simplify)
        btnAlternative = findViewById(R.id.btn_alternative)
        btnConcepts = findViewById(R.id.btn_concepts)
        btnMistakes = findViewById(R.id.btn_mistakes)
        btnFollowups = findViewById(R.id.btn_followups)

        tvExtras = findViewById(R.id.tv_extras)
        progressExtras = findViewById(R.id.progress_extras)

        btnMarkReviewed = findViewById(R.id.btn_mark_reviewed)

        tvExtras.visibility = View.GONE
        progressExtras.visibility = View.GONE

        btnBack.setOnClickListener {
            finish()
        }

        val item = qa ?: return

        tvSubject.text = subjectLabel(item.subject)
        tvQuestion.text = item.question
        tvDifficulty.text = difficultyLabel(item.difficulty)
        tvFinalAnswer.text = item.finalAnswer

        // Display question image.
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

        // Display solution steps.
        displaySteps(layoutSteps, item.steps.orEmpty())
    }

    // --------------------------------------------------
    // EVENT LISTENERS
    // --------------------------------------------------

    private fun setupListeners() {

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

        btnMarkReviewed.setOnClickListener {
            markReviewed()
        }
    }

    // --------------------------------------------------
    // SOLUTION STEPS
    // --------------------------------------------------

    private fun displaySteps(
        layoutSteps: LinearLayout,
        stepsJson: String
    ) {

        layoutSteps.removeAllViews()

        try {
            val steps = JSONArray(stepsJson)

            for (i in 0 until steps.length()) {

                val step = steps.optJSONObject(i) ?: continue

                addStepView(
                    layoutSteps,
                    i + 1,
                    step
                )
            }

        } catch (_: Exception) {

            val error = TextView(this)

            error.text = stepsJson
            error.setTextColor(
                ContextCompat.getColor(
                    this,
                    R.color.auth_foreground
                )
            )

            layoutSteps.addView(error)
        }
    }

    private fun addStepView(
        parent: LinearLayout,
        number: Int,
        step: JSONObject
    ) {

        val density = resources.displayMetrics.density

        fun dp(value: Int): Int {
            return (value * density).toInt()
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        // Step number.
        val stepNumber = TextView(this).apply {
            text = number.toString()
            gravity = Gravity.CENTER

            setTextColor(
                ContextCompat.getColor(
                    this@AnswerActivity,
                    R.color.auth_primary_foreground
                )
            )

            setBackgroundColor(
                ContextCompat.getColor(
                    this@AnswerActivity,
                    R.color.auth_brand
                )
            )
        }

        val numberParams = LinearLayout.LayoutParams(
            dp(24),
            dp(24)
        )

        numberParams.setMargins(
            0,
            0,
            dp(12),
            0
        )

        stepNumber.layoutParams = numberParams

        // Step content.
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val contentParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        )

        contentParams.bottomMargin = dp(16)
        content.layoutParams = contentParams

        // Step title.
        val title = step.optString("title", "")

        if (title.isNotBlank()) {

            val tvTitle = TextView(this).apply {
                text = title

                setTextColor(
                    ContextCompat.getColor(
                        this@AnswerActivity,
                        R.color.auth_foreground
                    )
                )

                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            }

            content.addView(tvTitle)
        }

        // Step body.
        val body = step.optString("body", "")

        if (body.isNotBlank()) {

            val tvBody = TextView(this).apply {
                text = body

                setTextColor(
                    ContextCompat.getColor(
                        this@AnswerActivity,
                        R.color.auth_foreground
                    )
                )

                textSize = 14f
            }

            content.addView(tvBody)
        }

        // Mathematical expression or code.
        val expr = step.optString("expr", "")

        if (expr.isNotBlank()) {

            val tvExpr = TextView(this).apply {
                text = expr

                setTextColor(
                    ContextCompat.getColor(
                        this@AnswerActivity,
                        R.color.auth_foreground
                    )
                )

                textSize = 14f
                typeface = Typeface.MONOSPACE

                setPadding(
                    dp(12),
                    dp(8),
                    dp(12),
                    dp(8)
                )

                setBackgroundColor(
                    ContextCompat.getColor(
                        this@AnswerActivity,
                        R.color.auth_surface
                    )
                )
            }

            val exprParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            exprParams.topMargin = dp(8)
            tvExpr.layoutParams = exprParams

            content.addView(tvExpr)
        }

        row.addView(stepNumber)
        row.addView(content)

        parent.addView(row)
    }

    // --------------------------------------------------
    // REVIEW AND XP
    // --------------------------------------------------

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

    private fun markReviewed() {

        val item = qa ?: return
        val now = System.currentTimeMillis()

        // Prevent multiple rewards on the same day.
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

    // --------------------------------------------------
    // AI EXTRA ACTIONS
    // --------------------------------------------------

    private fun onExtraAction(key: String) {

        if (extrasLoading) {
            return
        }

        activeExtraKey = key
        styleExtraButtons()

        // Try to load saved AI content first.
        val cached = readExtraField(key)

        if (!cached.isNullOrBlank()) {
            tvExtras.text = cached
            tvExtras.visibility = View.VISIBLE
            return
        }

        loadExtras(key)
    }

    private fun loadExtras(focusKey: String) {

        val apiKey = BuildConfig.GEMINI_API_KEY

        if (apiKey.isBlank()) {

            Toast.makeText(
                this,
                R.string.ask_no_api_key,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        val item = qa ?: return
        val backgroundExecutor = executor ?: return

        extrasLoading = true

        progressExtras.visibility = View.VISIBLE
        tvExtras.visibility = View.VISIBLE

        tvExtras.setText(
            R.string.answer_extras_loading
        )

        val prompt = buildExtrasPrompt(item)

        backgroundExecutor.execute {

            try {

                val raw = GeminiClient.ask(
                    apiKey,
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

                    if (isFinishing || isDestroyed) {
                        return@runOnUiThread
                    }

                    extrasLoading = false
                    progressExtras.visibility = View.GONE

                    val result = formatExtra(
                        extras,
                        focusKey
                    )

                    if (result.isNullOrBlank()) {

                        tvExtras.setText(
                            R.string.answer_extras_error
                        )

                    } else {
                        tvExtras.text = result
                    }
                }

            } catch (_: Exception) {

                runOnUiThread {

                    if (isFinishing || isDestroyed) {
                        return@runOnUiThread
                    }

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

    // --------------------------------------------------
    // READ CACHED AI CONTENT
    // --------------------------------------------------

    private fun readExtraField(key: String): String? {

        val extrasJson = qa?.extrasJson

        if (extrasJson.isNullOrBlank()) {
            return null
        }

        return try {

            val extras = JSONObject(extrasJson)

            formatExtra(
                extras,
                key
            )

        } catch (_: Exception) {
            null
        }
    }

    private fun formatExtra(
        extras: JSONObject,
        key: String
    ): String? {

        return try {

            val value = extras.opt(key)

            if (
                value == null ||
                value == JSONObject.NULL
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
                        .append(value.optString(i))
                }

                return result.toString()
            }

            value.toString()

        } catch (_: Exception) {
            null
        }
    }

    // --------------------------------------------------
    // GEMINI PROMPT
    // --------------------------------------------------

    private fun buildExtrasPrompt(
        item: QuestionAnswer
    ): String {

        return """
            You are an AI Study Mentor.

            Analyze the solved question below and provide additional
            learning support.

            Return ONLY valid JSON.
            Do not include Markdown or code fences.

            Use exactly this JSON structure:

            {
              "simplify": "A simpler explanation in English",
              "alternative": "Another way to solve the question in English",
              "concepts": [
                "Key concept 1",
                "Key concept 2"
              ],
              "mistakes": [
                "Common mistake 1",
                "Common mistake 2"
              ],
              "followUps": [
                "Follow-up question 1",
                "Follow-up question 2"
              ]
            }

            Requirements:
            - All values must be relevant to the original question.
            - Do not change the original final answer.
            - Keep explanations clear and educational.
            - Return all five fields.
            - Use strings for simplify and alternative.
            - Use arrays of strings for concepts, mistakes and followUps.

            Subject: ${item.subject}
            Difficulty: ${item.difficulty ?: "medium"}

            Question:
            ${item.question}

            Final answer:
            ${item.finalAnswer}

            Steps JSON:
            ${item.steps}
        """.trimIndent()
    }

    // --------------------------------------------------
    // AI ACTION BUTTON STYLES
    // --------------------------------------------------

    private fun styleExtraButtons() {

        styleAction(
            btnSimplify,
            activeExtraKey == KEY_SIMPLIFY
        )

        styleAction(
            btnAlternative,
            activeExtraKey == KEY_ALTERNATIVE
        )

        styleAction(
            btnConcepts,
            activeExtraKey == KEY_CONCEPTS
        )

        styleAction(
            btnMistakes,
            activeExtraKey == KEY_MISTAKES
        )

        styleAction(
            btnFollowups,
            activeExtraKey == KEY_FOLLOWUPS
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

    // --------------------------------------------------
    // SUBJECT AND DIFFICULTY LABELS
    // --------------------------------------------------

    private fun subjectLabel(subject: String?): String {

        return when (subject) {
            "math" -> getString(R.string.subject_math)
            "science" -> getString(R.string.subject_science)
            "code" -> getString(R.string.subject_code)
            "history" -> getString(R.string.subject_history)
            "language" -> getString(R.string.subject_language)
            else -> getString(R.string.subject_other)
        }
    }

    private fun difficultyLabel(
        difficulty: String?
    ): String {

        return when (difficulty) {

            "easy" -> getString(
                R.string.answer_difficulty_easy
            )

            "hard" -> getString(
                R.string.answer_difficulty_hard
            )

            else -> getString(
                R.string.answer_difficulty_medium
            )
        }
    }

    // --------------------------------------------------
    // JSON EXTRACTION
    // --------------------------------------------------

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

        throw IllegalArgumentException(
            "Gemini response does not contain valid JSON."
        )
    }

    // --------------------------------------------------
    // ACTIVITY LIFECYCLE
    // --------------------------------------------------

    override fun onDestroy() {

        executor?.shutdownNow()
        executor = null

        super.onDestroy()
    }
}
