package com.example.cooksearch

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.example.cooksearch.BuildConfig
import com.example.cooksearch.databinding.ActivityMainBinding
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import com.google.firebase.ktx.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val extractor = ReelRecipeExtractor()
    private val recipeStore by lazy { FirebaseRecipeStore() }
    private var lastRecipe: Recipe? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ensureFirebaseInitialized()

        binding.extractButton.setOnClickListener { onExtractClicked() }
        binding.saveButton.setOnClickListener { onSaveClicked() }

        handleSharedIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
    }

    private fun handleSharedIntent(incomingIntent: Intent) {
        if (Intent.ACTION_SEND == incomingIntent.action && incomingIntent.type == "text/plain") {
            val sharedText = incomingIntent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (sharedText.isNotBlank()) {
                binding.reelUrlInput.setText(sharedText.trim())
                binding.statusText.text = getString(R.string.status_placeholder)
            }
        }
    }

    private fun onExtractClicked() {
        val reelUrl = binding.reelUrlInput.text?.toString()?.trim().orEmpty()
        if (reelUrl.isBlank()) {
            binding.statusText.text = getString(R.string.status_missing_link)
            return
        }

        lifecycleScope.launch {
            setLoading(true)
            when (val result = extractor.extractFromReel(reelUrl)) {
                is ExtractionResult.Success -> {
                    showRecipe(result.recipe)
                    binding.statusText.text = getString(R.string.status_placeholder)
                }

                is ExtractionResult.Error -> {
                    binding.statusText.text = result.reason
                }
            }
            setLoading(false)
        }
    }

    private fun onSaveClicked() {
        val recipeToSave = lastRecipe
        if (recipeToSave == null) {
            binding.statusText.text = getString(R.string.status_extraction_failed)
            return
        }

        lifecycleScope.launch {
            setSaving(true)
            binding.statusText.text = getString(R.string.status_saving)
            val result = recipeStore.save(recipeToSave)
            if (result.isSuccess) {
                binding.statusText.text = getString(R.string.status_saved)
            } else {
                binding.statusText.text = result.exceptionOrNull()?.message
                    ?: getString(R.string.status_extraction_failed)
            }
            setSaving(false)
        }
    }

    private fun showRecipe(recipe: Recipe) {
        lastRecipe = recipe
        binding.recipeTitle.text = recipe.title
        binding.recipeSource.text = recipe.sourceUrl
        binding.ingredientsValue.text = recipe.ingredients.joinToString("\n") { "• $it" }
        binding.stepsValue.text = recipe.steps.mapIndexed { index, step -> "${index + 1}. $step" }
            .joinToString("\n")
    }

    private fun setLoading(isLoading: Boolean) {
        binding.loadingIndicator.isVisible = isLoading
        binding.extractButton.isEnabled = !isLoading
        binding.saveButton.isEnabled = !isLoading
    }

    private fun setSaving(isSaving: Boolean) {
        binding.saveButton.isEnabled = !isSaving
        binding.loadingIndicator.isVisible = isSaving
    }

    private fun ensureFirebaseInitialized() {
        try {
            Firebase.app
        } catch (e: IllegalStateException) {
            FirebaseApp.initializeApp(this)
        }
    }
}

data class Recipe(
    val title: String,
    val sourceUrl: String,
    val ingredients: List<String>,
    val steps: List<String>
)

sealed interface ExtractionResult {
    data class Success(val recipe: Recipe) : ExtractionResult
    data class Error(val reason: String) : ExtractionResult
}

class ReelRecipeExtractor(
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO
) {

    private val oembedEndpoint = "https://graph.facebook.com/v17.0/instagram_oembed"

    suspend fun extractFromReel(reelUrl: String): ExtractionResult = withContext(dispatcher) {
        if (!isInstagramReel(reelUrl)) {
            return@withContext ExtractionResult.Error("Le lien ne semble pas être un Reel Instagram.")
        }

        val accessToken = BuildConfig.INSTAGRAM_OEMBED_TOKEN
        if (accessToken.isBlank()) {
            return@withContext ExtractionResult.Error(
                "Token oEmbed manquant : ajoute instagramOembedToken dans gradle.properties."
            )
        }

        return@withContext try {
            val html = fetchOembedHtml(reelUrl, accessToken)
            val caption = parseCaptionFromHtml(html)
                ?: return@withContext ExtractionResult.Error("Impossible de récupérer le caption du Reel.")
            val recipe = buildRecipeFromCaption(caption, reelUrl)
            ExtractionResult.Success(recipe)
        } catch (e: Exception) {
            ExtractionResult.Error("Extraction impossible : ${e.message ?: "erreur inconnue"}")
        }
    }

    private fun fetchOembedHtml(reelUrl: String, accessToken: String): String {
        val encodedUrl = URLEncoder.encode(reelUrl, StandardCharsets.UTF_8.name())
        val requestUrl = "$oembedEndpoint?url=$encodedUrl&omitscript=true&access_token=$accessToken"
        val connection = URL(requestUrl).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        connection.doInput = true

        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        stream?.bufferedReader()?.use { reader ->
            val payload = reader.readText()
            if (responseCode !in 200..299) {
                throw IllegalStateException("oEmbed ${responseCode}: $payload")
            }
            val json = JSONObject(payload)
            return json.getString("html")
        } ?: throw IllegalStateException("Réponse oEmbed vide (code $responseCode)")
    }

    private fun parseCaptionFromHtml(html: String): String? {
        val doc = Jsoup.parse(html)
        return doc.selectFirst("blockquote p")?.text()?.takeIf { it.isNotBlank() }?.trim()
    }

    private fun buildRecipeFromCaption(caption: String, sourceUrl: String): Recipe {
        val lines = caption.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val (ingredients, steps) = splitIngredientsAndSteps(lines)
        val title = lines.firstOrNull()?.takeIf { it.isNotBlank() }?.take(80)
            ?: buildTitleFromUrl(sourceUrl)
        return Recipe(
            title = title ?: "Recette issue d'un Reel",
            sourceUrl = sourceUrl,
            ingredients = ingredients.ifEmpty { listOf("Ingrédients non détectés. Caption : $caption") },
            steps = steps.ifEmpty { listOf(caption) }
        )
    }

    private fun splitIngredientsAndSteps(lines: List<String>): Pair<List<String>, List<String>> {
        val ingredientLines = mutableListOf<String>()
        val stepLines = mutableListOf<String>()
        var stillIngredients = true
        for (line in lines) {
            val looksLikeIngredient = line.startsWith("-") || line.startsWith("•") ||
                Regex("^\\d").containsMatchIn(line) || line.contains("g ") || line.contains("ml ")
            if (stillIngredients && looksLikeIngredient) {
                ingredientLines.add(line.trimStart('-', '•', ' '))
            } else {
                stillIngredients = false
                stepLines.add(line)
            }
        }
        return ingredientLines to stepLines
    }

    private fun isInstagramReel(url: String): Boolean {
        val normalized = url.lowercase()
        return normalized.contains("instagram.com/reel") || normalized.contains("instagram.com/reels")
    }

    private fun buildTitleFromUrl(url: String): String {
        return Uri.parse(url).lastPathSegment?.replace("-", " ")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            ?: "Recette issue d'un Reel"
    }
}

class FirebaseRecipeStore(
    private val firestore: FirebaseFirestore = Firebase.firestore
) {
    private val collection = firestore.collection("recipes")

    suspend fun save(recipe: Recipe): Result<String> = try {
        val document = collection.add(
            mapOf(
                "title" to recipe.title,
                "sourceUrl" to recipe.sourceUrl,
                "ingredients" to recipe.ingredients,
                "steps" to recipe.steps,
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Result.success(document.id)
    } catch (e: Exception) {
        Result.failure(e)
    }
}
