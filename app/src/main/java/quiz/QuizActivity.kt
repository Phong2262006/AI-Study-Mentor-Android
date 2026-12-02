package com.aistudy.aistudy.quiz

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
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
import com.aistudy.aistudy.auth.LoginActivity
import com.aistudy.aistudy.database.AppDatabase
import com.aistudy.aistudy.database.ProfileDao
import com.aistudy.aistudy.database.QuestionAnswer
import com.aistudy.aistudy.database.QuestionAnswerDao
import com.aistudy.aistudy.database.QuizItem
import com.aistudy.aistudy.database.QuizItemDao
import com.aistudy.aistudy.database.QuizSession
import com.aistudy.aistudy.database.QuizSessionDao
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class QuizActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SUBJECT = "subject"

        private const val MIN_SOURCE_QA = 2
        private const val RECENT_LIMIT = 5
        private const val TARGET_ITEMS = 4
        private const val XP_PER_CORRECT = 10
    }

    private lateinit var qaDao: QuestionAnswerDao
    private lateinit var sessionDao: QuizSessionDao
    private lateinit var itemDao: QuizItemDao
    private lateinit var profileDao: ProfileDao

    private lateinit var executor: ExecutorService

    private var userId: Long = -1L
    private lateinit var subject: String
    private lateinit var session: QuizSession

    private val items = mutableListOf<QuizItem>()

    private var currentIndex = 0
    private var answered = false
    private var finishing = false

    private lateinit var layoutLoading: LinearLayout
    private lateinit var layoutQuiz: LinearLayout
    private lateinit var layoutResult: LinearLayout

    private lateinit var tvQuizTitle: TextView
    private lateinit var tvProgress: TextView
    private lateinit var tvItemType: TextView
    private lateinit var tvPrompt: TextView

    private lateinit var groupOptions: RadioGroup
    private lateinit var etAnswer: EditText

    private lateinit var layoutFeedback: LinearLayout
    private lateinit var tvFeedbackResult: TextView
    private lateinit var tvFeedbackCorrect: TextView
    private lateinit var tvExplanation: TextView

    private lateinit var btnPrimary: MaterialButton

    private lateinit var tvResultScore: TextView
    private lateinit var tvResultXp: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContentView(R.layout.activity_quiz)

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

        val subjectExtra = intent.getStringExtra(EXTRA_SUBJECT)

        if (subjectExtra.isNullOrBlank()) {
            Toast.makeText(
                this,
                R.string.quiz_error,
                Toast.LENGTH_SHORT
            ).show()

            finish()
            return
        }

        subject = subjectExtra

        userId = getSharedPreferences(
            LoginActivity.PREFS_AUTH,
            MODE_PRIVATE
        ).getLong(
            LoginActivity.KEY_USER_ID,
            -1L
        )

        if (userId == -1L) {
            finish()
            return
        }

        val db = AppDatabase.getInstance(this)

        qaDao = db.questionAnswerDao()
        sessionDao = db.quizSessionDao()
        itemDao = db.quizItemDao()
        profileDao = db.profileDao()

        executor = Executors.newSingleThreadExecutor()

        initializeViews()
        setupListeners()

        tvQuizTitle.text = getString(
            R.string.quiz_practice_on,
            subjectLabel(subject)
        )

        startGenerate()
    }

    // --------------------------------------------------
    // INITIALIZATION
    // --------------------------------------------------

    private fun initializeViews() {

        layoutLoading = findViewById(R.id.layout_loading)
        layoutQuiz = findViewById(R.id.layout_quiz)
        layoutResult = findViewById(R.id.layout_result)

        tvQuizTitle = findViewById(R.id.tv_quiz_title)
        tvProgress = findViewById(R.id.tv_progress)
        tvItemType = findViewById(R.id.tv_item_type)
        tvPrompt = findViewById(R.id.tv_prompt)

        groupOptions = findViewById(R.id.group_options)
        etAnswer = findViewById(R.id.et_answer)

        layoutFeedback = findViewById(R.id.layout_feedback)
        tvFeedbackResult = findViewById(R.id.tv_feedback_result)
        tvFeedbackCorrect = findViewById(R.id.tv_feedback_correct)
        tvExplanation = findViewById(R.id.tv_explanation)

        btnPrimary = findViewById(R.id.btn_primary)

        tvResultScore = findViewById(R.id.tv_result_score)
        tvResultXp = findViewById(R.id.tv_result_xp)

        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        val btnDone = findViewById<MaterialButton>(R.id.btn_done)

        btnBack.setOnClickListener {
            finish()
        }

        btnDone.setOnClickListener {
            finish()
        }

        showLoading()
    }

    private fun setupListeners() {
        btnPrimary.setOnClickListener {
            onPrimaryClick()
        }
    }

    // --------------------------------------------------
    // GENERATE QUIZ
    // --------------------------------------------------

    private fun startGenerate() {

        val apiKey = BuildConfig.GEMINI_API_KEY

        if (apiKey.isBlank() || apiKey == "YOUR_KEY_HERE") {
            Toast.makeText(
                this,
                R.string.quiz_no_api_key,
                Toast.LENGTH_LONG
            ).show()

            finish()
            return
        }

        showLoading()

        executor.execute {

            try {
                // Load source questions in the background.
                val sources = qaDao.getRecentByUserIdAndSubject(
                    userId,
                    subject,
                    RECENT_LIMIT
                )

                if (sources.size < MIN_SOURCE_QA) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this,
                                R.string.quiz_need_more,
                                Toast.LENGTH_LONG
                            ).show()

                            finish()
                        }
                    }

                    return@execute
                }

                val prompt = buildQuizPrompt(sources)

                val sourceIds = JSONArray()

                for (qa in sources) {
                    sourceIds.put(qa.id)
                }

                // Request quiz questions from Gemini.
                val raw = GeminiClient.ask(
                    apiKey,
                    prompt
                )

                val jsonText = extractJson(raw)
                val root = JSONObject(jsonText)
                val arr = root.getJSONArray("items")

                if (arr.length() == 0) {
                    throw IllegalStateException("Gemini returned no quiz items.")
                }

                // Create a new quiz session.
                val newSession = QuizSession().apply {
                    this.userId = this@QuizActivity.userId
                    this.subject = this@QuizActivity.subject
                    this.sourceQaIds = sourceIds.toString()
                    this.createdAt = System.currentTimeMillis()
                    this.score = 0
                    this.total = 0
                    this.completed = false
                }

                val sessionId = sessionDao.insert(newSession)
                newSession.id = sessionId

                val generated = mutableListOf<QuizItem>()

                val limit = minOf(
                    arr.length(),
                    TARGET_ITEMS
                )

                for (i in 0 until limit) {

                    val obj = arr.optJSONObject(i) ?: continue

                    val type = normalizeType(
                        obj.optString("type", "mcq")
                    )

                    val promptText = obj.optString(
                        "prompt",
                        ""
                    ).trim()

                    val correctAnswer = obj.optString(
                        "correctAnswer",
                        ""
                    ).trim()

                    val explanation = obj.optString(
                        "explanation",
                        ""
                    ).trim()

                    if (promptText.isBlank() || correctAnswer.isBlank()) {
                        continue
                    }

                    val options = obj.optJSONArray("options") ?: JSONArray()

                    // MCQ questions must have at least two options.
                    if (type == "mcq" && options.length() < 2) {
                        continue
                    }

                    val item = QuizItem().apply {
                        this.sessionId = sessionId
                        this.type = type
                        this.prompt = promptText
                        this.correctAnswer = correctAnswer
                        this.explanation = explanation
                        this.optionsJson = options.toString()
                        this.userAnswer = null
                        this.correct = null
                    }

                    item.id = itemDao.insert(item)
                    generated.add(item)
                }

                if (generated.isEmpty()) {
                    throw IllegalStateException("No valid quiz items were generated.")
                }

                newSession.total = generated.size
                sessionDao.update(newSession)

                runOnUiThread {

                    if (isFinishing || isDestroyed) {
                        return@runOnUiThread
                    }

                    session = newSession

                    items.clear()
                    items.addAll(generated)

                    currentIndex = 0
                    answered = false
                    finishing = false

                    showQuiz()
                    bindCurrentItem()
                }

            } catch (e: Exception) {

                runOnUiThread {

                    if (isFinishing || isDestroyed) {
                        return@runOnUiThread
                    }

                    Toast.makeText(
                        this,
                        R.string.quiz_error,
                        Toast.LENGTH_LONG
                    ).show()

                    finish()
                }
            }
        }
    }

    // --------------------------------------------------
    // QUIZ NAVIGATION
    // --------------------------------------------------

    private fun onPrimaryClick() {

        if (finishing) {
            return
        }

        if (!answered) {
            checkAnswer()
            return
        }

        if (currentIndex < items.size - 1) {

            currentIndex++
            answered = false

            bindCurrentItem()

        } else {
            finishQuiz()
        }
    }

    // --------------------------------------------------
    // CHECK ANSWER
    // --------------------------------------------------

    private fun checkAnswer() {

        if (items.isEmpty() || currentIndex !in items.indices) {
            return
        }

        val item = items[currentIndex]

        val userAnswer: String

        if (item.type == "mcq") {

            val checkedId = groupOptions.checkedRadioButtonId

            if (checkedId == -1) {
                Toast.makeText(
                    this,
                    R.string.quiz_select_option,
                    Toast.LENGTH_SHORT
                ).show()

                return
            }

            val selected = findViewById<RadioButton>(checkedId)

            userAnswer = selected.text.toString().trim()

        } else {

            userAnswer = etAnswer.text?.toString()?.trim().orEmpty()

            if (userAnswer.isEmpty()) {
                Toast.makeText(
                    this,
                    R.string.quiz_enter_answer,
                    Toast.LENGTH_SHORT
                ).show()

                return
            }
        }

        val correct = normalizeAnswer(userAnswer) ==
                normalizeAnswer(item.correctAnswer)

        item.userAnswer = userAnswer
        item.correct = correct

        // Save the answer in the background.
        executor.execute {
            try {
                itemDao.update(item)
            } catch (_: Exception) {
                // The current UI result is still displayed.
            }
        }

        answered = true

        layoutFeedback.visibility = View.VISIBLE

        if (correct) {

            tvFeedbackResult.setText(R.string.quiz_correct)

            tvFeedbackResult.setTextColor(
                ContextCompat.getColor(
                    this,
                    R.color.auth_brand
                )
            )

            tvFeedbackCorrect.visibility = View.GONE

        } else {

            tvFeedbackResult.setText(R.string.quiz_incorrect)

            tvFeedbackResult.setTextColor(
                ContextCompat.getColor(
                    this,
                    R.color.streak
                )
            )

            tvFeedbackCorrect.visibility = View.VISIBLE

            tvFeedbackCorrect.text = getString(
                R.string.quiz_correct_answer_label,
                item.correctAnswer
            )
        }

        tvExplanation.text = if (item.explanation.isNullOrBlank()) {
            "—"
        } else {
            item.explanation
        }

        setInputsEnabled(false)

        if (currentIndex < items.size - 1) {
            btnPrimary.setText(R.string.quiz_next)
        } else {
            btnPrimary.setText(R.string.quiz_finish)
        }
    }

    // --------------------------------------------------
    // BIND CURRENT QUESTION
    // --------------------------------------------------

    private fun bindCurrentItem() {

        if (items.isEmpty() || currentIndex !in items.indices) {
            return
        }

        val item = items[currentIndex]

        tvProgress.text = getString(
            R.string.quiz_progress,
            currentIndex + 1,
            items.size
        )

        tvItemType.text = typeLabel(item.type)
        tvPrompt.text = item.prompt

        layoutFeedback.visibility = View.GONE

        btnPrimary.setText(R.string.quiz_check)

        setInputsEnabled(true)

        groupOptions.removeAllViews()
        groupOptions.clearCheck()

        etAnswer.setText("")

        if (item.type == "mcq") {

            groupOptions.visibility = View.VISIBLE
            etAnswer.visibility = View.GONE

            try {
                val options = JSONArray(
                    item.optionsJson ?: "[]"
                )

                for (i in 0 until options.length()) {

                    val option = options.optString(i).trim()

                    if (option.isBlank()) {
                        continue
                    }

                    val radioButton = RadioButton(this).apply {
                        id = View.generateViewId()
                        text = option

                        setTextColor(
                            ContextCompat.getColor(
                                this@QuizActivity,
                                R.color.auth_foreground
                            )
                        )

                        setPadding(
                            8,
                            16,
                            8,
                            16
                        )
                    }

                    groupOptions.addView(radioButton)
                }

                if (groupOptions.childCount == 0) {
                    throw IllegalStateException("No options available.")
                }

            } catch (_: Exception) {

                Toast.makeText(
                    this,
                    R.string.quiz_error,
                    Toast.LENGTH_SHORT
                ).show()
            }

        } else {

            groupOptions.visibility = View.GONE
            etAnswer.visibility = View.VISIBLE
        }
    }

    // --------------------------------------------------
    // ENABLE / DISABLE INPUTS
    // --------------------------------------------------

    private fun setInputsEnabled(enabled: Boolean) {

        for (i in 0 until groupOptions.childCount) {
            groupOptions.getChildAt(i).isEnabled = enabled
        }

        etAnswer.isEnabled = enabled
    }

    // --------------------------------------------------
    // FINISH QUIZ
    // --------------------------------------------------

    private fun finishQuiz() {

        if (finishing || items.isEmpty()) {
            return
        }

        finishing = true
        btnPrimary.isEnabled = false

        val score = items.count {
            it.correct == true
        }

        val xpGain = score * XP_PER_CORRECT

        session.score = score
        session.total = items.size
        session.completed = true

        executor.execute {

            try {
                // Save session result.
                sessionDao.update(session)

                // Add XP for correct answers.
                if (xpGain > 0) {

                    val profile = profileDao.getByUserId(userId)

                    if (profile != null) {
                        profile.xp += xpGain
                        profileDao.update(profile)
                    }
                }

                runOnUiThread {

                    if (isFinishing || isDestroyed) {
                        return@runOnUiThread
                    }

                    layoutQuiz.visibility = View.GONE
                    layoutLoading.visibility = View.GONE
                    layoutResult.visibility = View.VISIBLE

                    tvResultScore.text = getString(
                        R.string.quiz_result_score,
                        score,
                        items.size
                    )

                    tvResultXp.text = getString(
                        R.string.quiz_result_xp,
                        xpGain
                    )
                }

            } catch (_: Exception) {

                runOnUiThread {

                    if (isFinishing || isDestroyed) {
                        return@runOnUiThread
                    }

                    finishing = false
                    btnPrimary.isEnabled = true

                    Toast.makeText(
                        this,
                        R.string.quiz_error,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // --------------------------------------------------
    // SCREEN STATES
    // --------------------------------------------------

    private fun showLoading() {
        layoutLoading.visibility = View.VISIBLE
        layoutQuiz.visibility = View.GONE
        layoutResult.visibility = View.GONE
    }

    private fun showQuiz() {
        layoutLoading.visibility = View.GONE
        layoutQuiz.visibility = View.VISIBLE
        layoutResult.visibility = View.GONE
    }

    // --------------------------------------------------
    // BUILD GEMINI PROMPT
    // --------------------------------------------------

    private fun buildQuizPrompt(
        sources: List<QuestionAnswer>
    ): String {

        val sb = StringBuilder()

        sb.append(
            """
            You are AI Study Mentor.
            Create a practice quiz from the student's recent questions.

            Return ONLY valid JSON. Do not use Markdown or code fences.

            Use this exact JSON structure:

            {
              "items": [
                {
                  "type": "mcq",
                  "prompt": "question text",
                  "options": ["A", "B", "C", "D"],
                  "correctAnswer": "exact matching option text",
                  "explanation": "why this is correct"
                },
                {
                  "type": "short",
                  "prompt": "question text",
                  "options": [],
                  "correctAnswer": "expected short answer",
                  "explanation": "brief explanation"
                },
                {
                  "type": "blank",
                  "prompt": "Fill in the blank: ...",
                  "options": [],
                  "correctAnswer": "word or phrase",
                  "explanation": "brief explanation"
                }
              ]
            }

            Rules:
            - Create exactly $TARGET_ITEMS items.
            - Mix question types when possible.
            - Include at least one mcq, one short and one blank if possible.
            - For mcq, provide exactly 4 distinct options.
            - For mcq, correctAnswer must exactly match one option.
            - All questions must be based on the source material.
            - Do not copy source questions word for word.
            - Use English only.
            - Keep explanations clear and educational.

            Subject: $subject

            Source questions:

            """.trimIndent()
        )

        for ((index, qa) in sources.withIndex()) {

            sb.append(index + 1)
                .append(". Question: ")
                .append(qa.question)
                .append("\n   Final answer: ")
                .append(qa.finalAnswer)
                .append("\n   Difficulty: ")
                .append(qa.difficulty ?: "medium")
                .append("\n\n")
        }

        return sb.toString()
    }

    // --------------------------------------------------
    // NORMALIZE QUESTION TYPE
    // --------------------------------------------------

    private fun normalizeType(type: String): String {

        return when (type.trim().lowercase()) {
            "short" -> "short"
            "blank" -> "blank"
            "mcq" -> "mcq"
            else -> "mcq"
        }
    }

    // --------------------------------------------------
    // NORMALIZE ANSWER
    // --------------------------------------------------

    private fun normalizeAnswer(value: String?): String {

        if (value == null) {
            return ""
        }

        return value
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase()
    }

    // --------------------------------------------------
    // QUESTION TYPE LABEL
    // --------------------------------------------------

    private fun typeLabel(type: String?): String {

        return when (type) {
            "short" -> getString(R.string.quiz_type_short)
            "blank" -> getString(R.string.quiz_type_blank)
            else -> getString(R.string.quiz_type_mcq)
        }
    }

    // --------------------------------------------------
    // SUBJECT LABEL
    // --------------------------------------------------

    private fun subjectLabel(value: String?): String {

        return when (value) {
            "math" -> getString(R.string.subject_math)
            "science" -> getString(R.string.subject_science)
            "code" -> getString(R.string.subject_code)
            "history" -> getString(R.string.subject_history)
            "language" -> getString(R.string.subject_language)
            else -> getString(R.string.subject_other)
        }
    }

    // --------------------------------------------------
    // EXTRACT JSON FROM GEMINI RESPONSE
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

        if (::executor.isInitialized) {
            executor.shutdownNow()
        }

        super.onDestroy()
    }
}