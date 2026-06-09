package com.example.mlkitpractice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.mlkit.genai.common.*
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                SpeechRecognitionScreen()
            }
        }
    }
}

@Composable
fun SpeechRecognitionScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var modelReady by remember { mutableStateOf(false) }
    var modelStatusText by remember { mutableStateOf("モデル確認前") }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var isRecording by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf("ボタンを押している間だけ話してください") }
    var recognitionJob by remember { mutableStateOf<Job?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        resultText = if (granted) {
            "マイク許可OK。ボタンを押しながら話してください"
        } else {
            "マイク許可がないため、音声認識できません"
        }
    }

    LaunchedEffect(Unit) {
        if (!hasMicPermission) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val recognizer = remember {
        val options = speechRecognizerOptions {
            locale = Locale.JAPAN
            preferredMode = SpeechRecognizerOptions.Mode.MODE_BASIC
        }

        SpeechRecognition.getClient(options)
    }

    LaunchedEffect(Unit) {
        try {
            val status = recognizer.checkStatus()

            when (status) {
                FeatureStatus.AVAILABLE -> {
                    modelReady = true
                    modelStatusText = "モデル状態: 利用可能"
                }

                FeatureStatus.DOWNLOADABLE -> {
                    modelStatusText = "モデル状態: ダウンロード中..."

                    recognizer.download().collect { downloadStatus ->
                        when (downloadStatus) {
                            is DownloadStatus.DownloadCompleted -> {
                                modelReady = true
                                modelStatusText = "モデル状態: ダウンロード完了"
                            }

                            is DownloadStatus.DownloadProgress -> {
                                modelStatusText = "モデル状態: ダウンロード中..."
                            }

                            is DownloadStatus.DownloadFailed -> {
                                modelReady = false
                                modelStatusText =
                                    "モデル状態: ダウンロード失敗 ${downloadStatus.e.message}"
                            }

                            else -> Unit
                        }
                    }
                }

                FeatureStatus.DOWNLOADING -> {
                    modelReady = false
                    modelStatusText = "モデル状態: すでにダウンロード中。少し待ってください"
                }

                FeatureStatus.UNAVAILABLE -> {
                    modelReady = false
                    modelStatusText = "モデル状態: この端末では利用不可"
                }

                else -> {
                    modelReady = false
                    modelStatusText = "モデル状態: $status"
                }
            }
        } catch (e: Exception) {
            modelReady = false
            modelStatusText = "モデル確認エラー: ${e.message}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            recognitionJob?.cancel()
            scope.launch {
                try {
                    recognizer.stopRecognition()
                    recognizer.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun startRecognition() {
        if (isRecording) return

        if (!hasMicPermission) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            resultText = "マイク権限を許可してください"
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            resultText = "マイク入力は Android 12 / API 31 以上の端末で試してください"
            return
        }

        if (!modelReady) {
            resultText = "モデル準備中です。完了してから話してください"
            return
        }

        isRecording = true
        resultText = "認識開始。話してください..."

        recognitionJob = scope.launch {
            try {
                collectSpeechText(
                    recognizer = recognizer,
                    onText = { text ->
                        resultText = if (text.isBlank()) {
                            "音声は検出中ですが、まだ文字がありません"
                        } else {
                            text
                        }
                    },
                    onError = { error ->
                        resultText = error
                        isRecording = false
                    }
                )
            } catch (e: Exception) {
                resultText = "認識エラー: ${e.message}"
                isRecording = false
            }
        }
    }

    fun stopRecognition() {
        if (!isRecording) return

        isRecording = false

        scope.launch {
            try {
                recognizer.stopRecognition()
            } catch (_: Exception) {
            }

            recognitionJob?.cancel()
            recognitionJob = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(62.dp)
    ) {

        Text(
            text = if (hasMicPermission) {
                "マイク権限: 許可済み"
            } else {
                "マイク権限: 未許可"
            }
        )

        Text(text = modelStatusText)
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (isRecording) {
                    stopRecognition()
                } else {
                    startRecognition()
                }
            }
        ) {
            Text(
                text = if (isRecording) {
                    "停止"
                } else {
                    "認識開始"
                }
            )
        }

        Text(
            text = resultText,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private suspend fun collectSpeechText(
    recognizer: SpeechRecognizer,
    onText: (String) -> Unit,
    onError: (String) -> Unit
) {
    val request = speechRecognizerRequest {
        audioSource = AudioSource.fromMic()
    }

    recognizer.startRecognition(request).collect { response ->
        when (response) {
            is SpeechRecognizerResponse.PartialTextResponse -> {
                onText(response.text)
            }

            is SpeechRecognizerResponse.FinalTextResponse -> {
                onText(response.text)
            }

            is SpeechRecognizerResponse.CompletedResponse -> {
                // 認識完了
            }

            is SpeechRecognizerResponse.ErrorResponse -> {
                onError("認識エラー: ${response.e.message}")
            }
        }
    }
}