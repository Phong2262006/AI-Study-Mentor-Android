
package com.aistudy.aistudy.ask

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.aistudy.aistudy.BuildConfig
import com.aistudy.aistudy.R
import com.aistudy.aistudy.answer.AnswerActivity
import com.aistudy.aistudy.auth.LoginActivity
import com.aistudy.aistudy.database.AppDatabase
import com.aistudy.aistudy.database.QuestionAnswer
import com.google.android.material.button.MaterialButton
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class AskFragment : Fragment() {

    companion object {
        private const val TAG = "AskFragment"
        private const val XP_PER_QUESTION = 50

        private val SUBJECTS = setOf(
            "math", "science", "code",
            "history", "language", "other"
        )

        private fun encodeFileBase64(file: File): String {
            FileInputStream(file).use { input ->
                ByteArrayOutputStream().use { output ->
                    val buffer = ByteArray(8192)

                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count)
                    }

                    return Base64.encodeToString(
                        output.toByteArray(),
                        Base64.NO_WRAP
                    )
                }
            }
        }

        private fun maskKey(key: String?): String {
            if (key.isNullOrBlank() || key.length < 8) {
                return "(invalid)"
            }

            return "${key.take(4)}...${key.takeLast(4)}"
        }

        private fun truncate(
            value: String?,
            maxLength: Int
        ): String {
            if (value == null) return "null"

            return if (value.length <= maxLength) {
                value
            } else {
                value.take(maxLength) + "..."
            }
        }
    }

    private lateinit var editQuestion: EditText
    private lateinit var btnSend: MaterialButton
    private lateinit var btnCamera: MaterialButton
    private lateinit var btnGallery: MaterialButton
    private lateinit var progressLoading: ProgressBar
    private lateinit var layoutImagePreview: LinearLayout
    private lateinit var imgPreview: ImageView

    private var executor: ExecutorService? = null
    private var selectedImageFile: File? = null
    private var selectedMimeType: String? = null
    private var cameraFile: File? = null

    private lateinit var requestCameraPermission:
            ActivityResultLauncher<String>

    private lateinit var takePicture:
            ActivityResultLauncher<Uri>

    private lateinit var pickImage:
            ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestCameraPermission = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                launchCamera()
            } else {
                context?.let {
                    Toast.makeText(
                        it,
                        R.string.ask_permission_camera,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        takePicture = registerForActivityResult(
            ActivityResultContracts.TakePicture()
        ) { success ->

            val file = cameraFile

            if (
                success &&
                file != null &&
                file.exists() &&
                file.length() > 0L
            ) {
                setSelectedImage(file, "image/jpeg")
            } else {
                context?.let {
                    Toast.makeText(
                        it,
                        R.string.ask_image_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        pickImage = registerForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->

            if (uri == null) {
                return@registerForActivityResult
            }

            try {
                val copiedFile = copyUriToQaImages(uri)

                val mimeType =
                    requireContext().contentResolver.getType(uri)
                        ?.takeIf { it.startsWith("image/") }
                        ?: "image/jpeg"

                setSelectedImage(copiedFile, mimeType)

            } catch (exception: Exception) {

                Log.e(TAG, "Unable to copy selected image", exception)

                context?.let {
                    Toast.makeText(
                        it,
                        R.string.ask_image_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(
            R.layout.fragment_ask,
            container,
            false
        )
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)

        editQuestion = view.findViewById(R.id.edit_question)
        btnSend = view.findViewById(R.id.btn_send)
        btnCamera = view.findViewById(R.id.btn_camera)
        btnGallery = view.findViewById(R.id.btn_gallery)

        progressLoading =
            view.findViewById(R.id.progress_loading)

        layoutImagePreview =
            view.findViewById(R.id.layout_image_preview)

        imgPreview =
            view.findViewById(R.id.img_preview)

        executor = Executors.newSingleThreadExecutor()

        btnSend.setOnClickListener {
            submitQuestion()
        }

        btnCamera.setOnClickListener {
            ensureCameraPermission()
        }

        btnGallery.setOnClickListener {
            pickImage.launch("image/*")
        }

        view.findViewById<View>(
            R.id.btn_remove_image
        ).setOnClickListener {
            clearSelectedImage()
        }

        view.findViewById<View>(
            R.id.btn_suggestion_1
        ).setOnClickListener {
            editQuestion.setText(
                getString(R.string.ask_suggestion_1)
            )
        }

        view.findViewById<View>(
            R.id.btn_suggestion_2
        ).setOnClickListener {
            editQuestion.setText(
                getString(R.string.ask_suggestion_2)
            )
        }

        view.findViewById<View>(
            R.id.btn_suggestion_3
        ).setOnClickListener {
            editQuestion.setText(
                getString(R.string.ask_suggestion_3)
            )
        }

        view.findViewById<View>(
            R.id.btn_suggestion_4
        ).setOnClickListener {
            editQuestion.setText(
                getString(R.string.ask_suggestion_4)
            )
        }
    }

    private fun ensureCameraPermission() {

        val currentContext = context ?: return

        if (
            ContextCompat.checkSelfPermission(
                currentContext,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            launchCamera()
        } else {
            requestCameraPermission.launch(
                Manifest.permission.CAMERA
            )
        }
    }

    private fun launchCamera() {

        try {
            val currentContext = requireContext()

            val directory = File(
                currentContext.cacheDir,
                "camera"
            )

            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException(
                    "Cannot create camera cache directory"
                )
            }

            val file = File(
                directory,
                "capture_${System.currentTimeMillis()}.jpg"
            )

            cameraFile = file

            val uri = FileProvider.getUriForFile(
                currentContext,
                "${currentContext.packageName}.fileprovider",
                file
            )

            takePicture.launch(uri)

        } catch (exception: Exception) {

            Log.e(TAG, "Unable to launch camera", exception)

            context?.let {
                Toast.makeText(
                    it,
                    R.string.ask_image_error,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun getQaImagesDirectory(): File {

        val directory = File(
            requireContext().filesDir,
            "qa_images"
        )

        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException(
                "Cannot create qa_images directory"
            )
        }

        return directory
    }

    private fun copyUriToQaImages(uri: Uri): File {

        val outputFile = File(
            getQaImagesDirectory(),
            "qa_${System.currentTimeMillis()}.jpg"
        )

        val inputStream =
            requireContext().contentResolver.openInputStream(uri)
                ?: throw IllegalStateException(
                    "Cannot open selected image"
                )

        inputStream.use { input ->

            FileOutputStream(outputFile).use { output ->

                val buffer = ByteArray(8192)

                while (true) {
                    val count = input.read(buffer)

                    if (count == -1) break

                    output.write(buffer, 0, count)
                }

                output.flush()
            }
        }

        if (!outputFile.exists() || outputFile.length() == 0L) {
            outputFile.delete()

            throw IllegalStateException(
                "Selected image is empty"
            )
        }

        return outputFile
    }

    private fun persistCameraToQaImages(
        source: File
    ): File {

        val outputFile = File(
            getQaImagesDirectory(),
            "qa_${System.currentTimeMillis()}.jpg"
        )

        FileInputStream(source).use { input ->

            FileOutputStream(outputFile).use { output ->

                val buffer = ByteArray(8192)

                while (true) {
                    val count = input.read(buffer)

                    if (count == -1) break

                    output.write(buffer, 0, count)
                }

                output.flush()
            }
        }

        if (!outputFile.exists() || outputFile.length() == 0L) {
            outputFile.delete()

            throw IllegalStateException(
                "Captured image is empty"
            )
        }

        return outputFile
    }

    private fun setSelectedImage(
        file: File,
        mimeType: String
    ) {

        if (!isAdded || view == null) {
            return
        }

        selectedImageFile = file
        selectedMimeType = mimeType

        imgPreview.setImageBitmap(
            BitmapFactory.decodeFile(file.absolutePath)
        )

        layoutImagePreview.visibility = View.VISIBLE
    }

    private fun clearSelectedImage() {

        selectedImageFile = null
        selectedMimeType = null

        imgPreview.setImageDrawable(null)

        layoutImagePreview.visibility = View.GONE
    }

    private fun submitQuestion() {

        val questionInput =
            editQuestion.text.toString().trim()

        val imageFile = selectedImageFile?.takeIf {
            it.exists() && it.length() > 0L
        }

        val hasImage = imageFile != null

        if (questionInput.isEmpty() && !hasImage) {

            Toast.makeText(
                requireContext(),
                R.string.ask_empty_both,
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        val question = questionInput.ifEmpty {
            getString(R.string.ask_image_default_question)
        }

        val apiKey = BuildConfig.GEMINI_API_KEY

        if (
            apiKey.isBlank() ||
            apiKey == "YOUR_KEY_HERE"
        ) {

            Log.e(
                TAG,
                "Gemini API key is missing or still uses the placeholder"
            )

            Toast.makeText(
                requireContext(),
                R.string.ask_no_api_key,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        val currentContext = requireContext()

        val preferences =
            currentContext.getSharedPreferences(
                LoginActivity.PREFS_AUTH,
                0
            )

        val userId = preferences.getLong(
            LoginActivity.KEY_USER_ID,
            -1L
        )

        if (userId <= 0L) {

            Toast.makeText(
                currentContext,
                R.string.ask_error,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        val database =
            AppDatabase.getInstance(currentContext)

        val profileDao = database.profileDao()
        val qaDao = database.questionAnswerDao()

        setLoading(true)

        val profileAndPrompt = try {

            val profile = profileDao.getByUserId(userId)

            val level = profile?.level ?: "high"
            val style = profile?.style ?: "stepwise"

            Triple(
                profile,
                buildPrompt(question, level, style),
                userId
            )

        } catch (exception: Exception) {

            Log.e(
                TAG,
                "Unable to load user profile",
                exception
            )

            setLoading(false)

            Toast.makeText(
                currentContext,
                R.string.ask_error,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        val profile = profileAndPrompt.first
        val prompt = profileAndPrompt.second
        val questionToSave = question
        val mimeType = selectedMimeType

        val worker = executor

        if (worker == null || worker.isShutdown) {

            setLoading(false)

            Toast.makeText(
                currentContext,
                R.string.ask_error,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        worker.execute {

            try {

                var imageBase64: String? = null
                var savedImagePath: String? = null
                var mime = mimeType

                if (hasImage && imageFile != null) {

                    val parentName =
                        imageFile.parentFile?.name

                    val persistedFile =
                        if (parentName == "qa_images") {
                            imageFile
                        } else {
                            persistCameraToQaImages(imageFile)
                        }

                    savedImagePath =
                        persistedFile.absolutePath

                    imageBase64 =
                        encodeFileBase64(persistedFile)

                    mime = mime
                        ?.takeIf { it.startsWith("image/") }
                        ?: "image/jpeg"

                    Log.d(
                        TAG,
                        "Image ready: path=$savedImagePath, " +
                                "base64Length=${imageBase64.length}"
                    )
                }

                Log.d(
                    TAG,
                    "Submitting question: length=${questionToSave.length}, " +
                            "hasImage=$hasImage, apiKey=${maskKey(apiKey)}"
                )

                val rawResponse = GeminiClient.ask(
                    apiKey,
                    prompt,
                    imageBase64,
                    mime
                )

                if (rawResponse.isBlank()) {
                    throw IllegalStateException(
                        "Gemini returned an empty response"
                    )
                }

                Log.d(
                    TAG,
                    "Gemini response preview=${truncate(rawResponse, 300)}"
                )

                val jsonObject = JSONObject(
                    extractJson(rawResponse)
                )

                val subjectFromAi =
                    jsonObject.optString("subject", "other")

                val subject =
                    subjectFromAi.takeIf {
                        it in SUBJECTS
                    } ?: "other"

                val difficultyFromAi =
                    jsonObject.optString("difficulty", "medium")

                val difficulty =
                    difficultyFromAi.takeIf {
                        it == "easy" ||
                                it == "medium" ||
                                it == "hard"
                    } ?: "medium"

                val stepsArray =
                    jsonObject.optJSONArray("steps")
                        ?: throw IllegalArgumentException(
                            "Response is missing the steps array"
                        )

                val finalAnswer =
                    jsonObject.optString(
                        "finalAnswer",
                        ""
                    ).trim()

                if (finalAnswer.isEmpty()) {
                    throw IllegalArgumentException(
                        "Response is missing finalAnswer"
                    )
                }

                val qa = QuestionAnswer().apply {

                    this.userId = userId
                    this.subject = subject
                    this.question = questionToSave
                    this.steps = stepsArray.toString()
                    this.finalAnswer = finalAnswer
                    this.starred = false
                    this.createdAt = System.currentTimeMillis()
                    this.difficulty = difficulty
                    this.extrasJson = null
                    this.reviewedAt = 0
                    this.imagePath = savedImagePath
                    this.reviewedSeconds = 0
                }

                val qaId = qaDao.insert(qa)

                if (profile != null) {

                    profile.xp += XP_PER_QUESTION

                    profileDao.update(profile)
                }

                activity?.runOnUiThread {

                    if (!isAdded || view == null) {
                        return@runOnUiThread
                    }

                    setLoading(false)

                    clearSelectedImage()

                    editQuestion.setText("")

                    val intent = Intent(
                        requireContext(),
                        AnswerActivity::class.java
                    ).apply {
                        putExtra(
                            AnswerActivity.EXTRA_QA_ID,
                            qaId
                        )
                    }

                    startActivity(intent)
                } ?: Log.w(
                    TAG,
                    "Fragment is no longer attached; answer was saved with id=$qaId"
                )

            } catch (exception: Exception) {

                Log.e(
                    TAG,
                    "Question submission failed",
                    exception
                )

                showError()
            }
        }
    }

    private fun showError() {

        activity?.runOnUiThread {

            if (!isAdded || view == null) {
                return@runOnUiThread
            }

            setLoading(false)

            Toast.makeText(
                requireContext(),
                R.string.ask_error,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun setLoading(loading: Boolean) {

        if (!isAdded || view == null) {
            return
        }

        btnSend.isEnabled = !loading
        btnCamera.isEnabled = !loading
        btnGallery.isEnabled = !loading

        btnSend.setText(
            if (loading) {
                R.string.ask_sending
            } else {
                R.string.ask_send
            }
        )

        progressLoading.visibility =
            if (loading) View.VISIBLE else View.GONE
    }

    private fun buildPrompt(
        question: String,
        level: String?,
        style: String?
    ): String {

        val levelText = when (level) {

            "junior" ->
                "middle school student (grades 6-9)"

            "uni" ->
                "university student"

            else ->
                "high school student (grades 10-12)"
        }

        val styleText = when (style) {

            "short" ->
                "Answer briefly and go straight to the point."

            "detailed" ->
                "Explain in detail and include examples when useful."

            else ->
                "Explain step by step, with one main idea in each step."
        }

        return """
            You are AI Study Mentor, a study tutor for a $levelText.
            $styleText
            Always answer in English.
            Put mathematical formulas in the "expr" field of the matching step.
            Classify the subject correctly: math, science, code, history, language, or other.
            Rate the difficulty as easy, medium, or hard for this student.
            If an image is attached, carefully read the problem from the image.

            Return ONLY valid JSON. Do not include Markdown fences or extra text.
            Use exactly this JSON structure:
            {
              "subject": "math|science|code|history|language|other",
              "difficulty": "easy|medium|hard",
              "steps": [
                {
                  "title": "optional step title",
                  "body": "required explanation",
                  "expr": "optional mathematical expression"
                }
              ],
              "finalAnswer": "final answer as a string"
            }

            Question:
            $question
        """.trimIndent()
    }

    private fun extractJson(rawResponse: String): String {

        val cleaned = rawResponse.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val startIndex = cleaned.indexOf('{')
        val endIndex = cleaned.lastIndexOf('}')

        if (
            startIndex < 0 ||
            endIndex <= startIndex
        ) {
            throw IllegalArgumentException(
                "Gemini response does not contain a valid JSON object"
            )
        }

        return cleaned.substring(
            startIndex,
            endIndex + 1
        )
    }

    override fun onDestroyView() {

        executor?.shutdown()
        executor = null

        super.onDestroyView()
    }
}
