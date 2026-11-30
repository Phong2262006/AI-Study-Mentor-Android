package com.aistudy.aistudy.answer

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.aistudy.aistudy.R
import com.aistudy.aistudy.database.AppDatabase
import org.json.JSONArray

class AnswerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_QA_ID = "qa_id"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_answer)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val qaId = intent.getLongExtra(EXTRA_QA_ID, -1)
        if (qaId == -1L) {
            Toast.makeText(this, R.string.answer_not_found, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val item = AppDatabase.getInstance(this).questionAnswerDao().getById(qaId)
        if (item == null) {
            Toast.makeText(this, R.string.answer_not_found, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        val tvSubject = findViewById<TextView>(R.id.tv_subject)
        val tvQuestion = findViewById<TextView>(R.id.tv_question)
        val layoutSteps = findViewById<LinearLayout>(R.id.layout_steps)
        val tvFinalAnswer = findViewById<TextView>(R.id.tv_final_answer)

        btnBack.setOnClickListener { finish() }
        tvSubject.text = subjectLabel(item.subject)
        tvQuestion.text = item.question
        tvFinalAnswer.text = item.finalAnswer

        try {
            val steps = JSONArray(item.steps ?: "[]")
            for (i in 0 until steps.length()) {
                val step = steps.getJSONObject(i)
                addStepView(
                    layoutSteps,
                    i + 1,
                    step.optString("title", ""),
                    step.optString("body", ""),
                    step.optString("expr", "")
                )
            }
        } catch (ignored: Exception) {
        }
    }

    private fun addStepView(
        container: LinearLayout,
        number: Int,
        title: String,
        body: String,
        expr: String
    ) {
        val density = resources.displayMetrics.density

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_auth_input)
        val pad = (14 * density).toInt()
        card.setPadding(pad, pad, pad, pad)
        val cardParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        cardParams.bottomMargin = (10 * density).toInt()
        card.layoutParams = cardParams

        val header = TextView(this)
        header.text = if (title.isNotEmpty()) "Step $number: $title" else "Step $number"
        header.setTextColor(ContextCompat.getColor(this, R.color.auth_brand))
        header.textSize = 13f
        header.setTypeface(null, Typeface.BOLD)
        card.addView(header)

        if (body.isNotEmpty()) {
            val tvBody = TextView(this)
            tvBody.text = body
            tvBody.setTextColor(ContextCompat.getColor(this, R.color.auth_foreground))
            tvBody.textSize = 14f
            val bodyParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            bodyParams.topMargin = (6 * density).toInt()
            tvBody.layoutParams = bodyParams
            card.addView(tvBody)
        }

        if (expr.isNotEmpty()) {
            val tvExpr = TextView(this)
            tvExpr.text = expr
            tvExpr.setTextColor(ContextCompat.getColor(this, R.color.auth_foreground))
            tvExpr.textSize = 14f
            tvExpr.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            val exprParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            exprParams.topMargin = (6 * density).toInt()
            tvExpr.layoutParams = exprParams
            card.addView(tvExpr)
        }

        container.addView(card)
    }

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
}
