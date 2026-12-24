package com.siercorp.animate

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siercorp.animate.motion.ReferenceMotionAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val bg = Color(0xFF090A0C)
private val panel = Color(0xFF17191E)
private val neon = Color(0xFFFFE500)
private val muted = Color(0xFF9A9DA5)
private fun valuesName(item: MediaItem, video: Boolean) = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_") + if (video) ".mp4" else ".jpg"
private data class MediaItem(val id: Long, val name: String, val uri: String, val video: Boolean, val deleted: Boolean = false)

class MainActivity : ComponentActivity() {
 override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { AnimateApp() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnimateApp() {
 val context = LocalContext.current
 val prefs = remember { context.getSharedPreferences("sier_animate_library", 0) }
 fun saveItems(items: List<MediaItem>) {
  val arr = JSONArray()
  items.forEach { x -> arr.put(JSONObject().put("id", x.id).put("name", x.name).put("uri", x.uri).put("video", x.video).put("deleted", x.deleted)) }
  prefs.edit().putString("items", arr.toString()).apply()
 }
 fun readItems(): List<MediaItem> = try {
  val arr = JSONArray(prefs.getString("items", "[]"))
  (0 until arr.length()).map { i -> val x = arr.getJSONObject(i); MediaItem(x.getLong("id"), x.getString("name"), x.getString("uri"), x.getBoolean("video"), x.optBoolean("deleted")) }
 } catch (_: Exception) { emptyList() }
 var page by remember { mutableStateOf("Início") }
 var feature by remember { mutableStateOf("Animar fotografia") }
 var library by remember { mutableStateOf(readItems()) }
 LaunchedEffect(library) { saveItems(library) }
 var selected by remember { mutableStateOf(setOf<Long>()) }
 var selecting by remember { mutableStateOf(false) }
 var message by remember { mutableStateOf("") }
 var pendingGalleryItem by remember { mutableStateOf<MediaItem?>(null) }
 var animationPhotoUri by remember { mutableStateOf<Uri?>(null) }
 var animationPhotoName by remember { mutableStateOf("") }
 var animationVideoUri by remember { mutableStateOf<Uri?>(null) }
 var animationVideoName by remember { mutableStateOf("") }
 var animationAudioUri by remember { mutableStateOf<Uri?>(null) }
 var animationAudioName by remember { mutableStateOf("") }
 var movementText by remember { mutableStateOf("") }
 var processing by remember { mutableStateOf(false) }
 val scope = rememberCoroutineScope()
 fun saveToGallery(item: MediaItem) {
  try {
   val resolver = context.contentResolver
   val source = Uri.parse(item.uri)
   val mime = if (item.video) "video/mp4" else resolver.getType(source) ?: "image/jpeg"
   val collection = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
   val values = ContentValues().apply {
    put(MediaStore.MediaColumns.DISPLAY_NAME, item.name.replace(Regex("[^A-Za-z0-9._-]"), "_") + if (item.video) ".mp4" else ".jpg")
    put(MediaStore.MediaColumns.MIME_TYPE, mime)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
     put(MediaStore.MediaColumns.RELATIVE_PATH, if (item.video) Environment.DIRECTORY_MOVIES + "/SIER ANIMATE" else Environment.DIRECTORY_PICTURES + "/SIER ANIMATE")
     put(MediaStore.MediaColumns.IS_PENDING, 1)
    } else {
     val folder = File(Environment.getExternalStoragePublicDirectory(if (item.video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES), "SIER ANIMATE")
     folder.mkdirs()
     put(MediaStore.MediaColumns.DATA, File(folder, valuesName(item, item.video)).absolutePath)
    }
   }
   val target = resolver.insert(collection, values) ?: throw Exception("Não foi possível criar o arquivo na galeria.")
   resolver.openInputStream(source).use { input ->
    resolver.openOutputStream(target).use { output ->
     if (input == null || output == null) throw Exception("Não foi possível acessar o arquivo.")
     input.copyTo(output)
    }
   }
   if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
    resolver.update(target, done, null, null)
   }
   message = "Salvo na galeria do celular."
  } catch (e: Exception) { message = "Não foi possível salvar na galeria: " + (e.message ?: "erro ao copiar arquivo") }
 }
 val photo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let {
  try { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
  if (page == "Ferramenta") { animationPhotoUri = it; animationPhotoName = it.lastPathSegment?.substringAfterLast("/") ?: "Imagem selecionada"; animationVideoUri = null; animationVideoName = ""; animationAudioUri = null; animationAudioName = ""; message = "Imagem selecionada." } else { library = library + MediaItem(System.currentTimeMillis(), "Imagem importada", it.toString(), false); message = "Imagem salva na biblioteca." }
 } }
 val video = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let {
  try { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
  if (page == "Ferramenta") { if (animationPhotoUri == null) message = "Escolha primeiro a foto da pessoa." else { animationVideoUri = it; animationVideoName = it.lastPathSegment?.substringAfterLast("/") ?: "Vídeo de referência"; message = "Vídeo escolhido. A foto e os movimentos estão prontos para transformar." } } else { library = library + MediaItem(System.currentTimeMillis(), "Vídeo importado", it.toString(), true); message = "Vídeo salvo na biblioteca." }
 } }
 val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let {
  try { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
  animationAudioUri = it
  animationAudioName = it.lastPathSegment?.substringAfterLast("/") ?: "Áudio selecionado"
  message = "Áudio selecionado."
 } }
 val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
  val item = pendingGalleryItem
  pendingGalleryItem = null
  if (granted && item != null) saveToGallery(item) else if (!granted) message = "Permissão necessária para salvar na galeria."
 }
 MaterialTheme(colorScheme = darkColorScheme(primary = neon, background = bg, surface = panel, onPrimary = Color.Black, onBackground = Color.White, onSurface = Color.White)) {
  Scaffold(containerColor = bg, topBar = {
   TopAppBar(title = { Column { Text("SIER ANIMATE", color = neon, fontWeight = FontWeight.Black, letterSpacing = 2.sp); Text("DÊ VIDA ÀS SUAS IDEIAS", color = muted, fontSize = 10.sp) } },
    actions = { if (page == "Criações") TextButton(onClick = { selecting = !selecting; selected = emptySet() }) { Text(if (selecting) "Cancelar" else "Selecionar", color = neon) }; IconButton(onClick = { page = "Configurações" }) { Icon(Icons.Default.Settings, null, tint = neon) } },
    colors = TopAppBarDefaults.topAppBarColors(containerColor = bg))
  }, bottomBar = {
   NavigationBar(containerColor = panel) {
    listOf("Início", "Criações", "Lixeira").forEach { p ->
     NavigationBarItem(selected = page == p, onClick = { page = p; selecting = false; selected = emptySet() },
      icon = { Icon(when(p) { "Início" -> Icons.Default.Home; "Criações" -> Icons.Default.Movie; else -> Icons.Default.Delete }, null) },
      label = { Text(p) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = neon, selectedTextColor = neon, indicatorColor = Color(0xFF383300), unselectedIconColor = muted, unselectedTextColor = muted))
    }
   }
  }) { pad ->
   Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)) {
    when(page) {
     "Início" -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 14.dp)) {
      item { Column(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(20.dp)).padding(18.dp)) {
       Text("SUA FOTO. UMA NOVA VIDA.", color = neon, fontSize = 19.sp, fontWeight = FontWeight.Black)
       Text("Crie, transforme e organize suas animações.", color = Color.White, fontSize = 13.sp)
       Spacer(Modifier.height(12.dp))
       Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { photo.launch(arrayOf("image/*")) }, colors = ButtonDefaults.buttonColors(containerColor = neon, contentColor = Color.Black)) { Icon(Icons.Default.AddPhotoAlternate, null); Text(" Escolher foto") }
        OutlinedButton(onClick = { video.launch(arrayOf("video/*")) }) { Text("Vídeo", color = neon) }
       }
      } }
      item { Text("FERRAMENTAS CRIATIVAS", color = neon, fontWeight = FontWeight.Bold) }
      items(listOf("Animar fotografia", "Trocar rosto em vídeo", "Foto falando ou cantando", "Transformar em desenho", "Minha voz", "Movimentação por texto")) { name ->
       Row(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(14.dp)).clickable { feature = name; page = "Ferramenta" }.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.AutoAwesome, null, tint = neon); Spacer(Modifier.width(12.dp)); Text(name, color = Color.White, modifier = Modifier.weight(1f)); Icon(Icons.Default.ChevronRight, null, tint = neon)
       }
      }
      item { Text("MINHAS CRIAÇÕES: " + library.count { !it.deleted }, color = neon) }
     }
     "Ferramenta" -> {
      val needsPhoto = feature != "Minha voz"
      val needsVideo = feature == "Animar fotografia" || feature == "Trocar rosto em vídeo"
      val needsAudio = feature == "Foto falando ou cantando" || feature == "Minha voz"
      val needsText = feature == "Movimentação por texto"
      val ready = (!needsPhoto || animationPhotoUri != null) &&
       (!needsVideo || animationVideoUri != null) &&
       (!needsAudio || animationAudioUri != null) &&
       (!needsText || movementText.isNotBlank())
      Column(Modifier.padding(top = 26.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
       Text(feature.uppercase(), color = neon, fontSize = 21.sp, fontWeight = FontWeight.Black)
       if (needsPhoto) {
        Button(onClick = { photo.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = neon, contentColor = Color.Black)) { Text("1 • Escolher imagem") }
        Text(if (animationPhotoUri == null) "Nenhuma imagem selecionada" else "Imagem: $animationPhotoName", color = if (animationPhotoUri == null) muted else neon, fontSize = 12.sp)
       }
       if (needsVideo) {
        OutlinedButton(onClick = { video.launch(arrayOf("video/*")) }, enabled = animationPhotoUri != null, modifier = Modifier.fillMaxWidth()) { Text("2 • Escolher vídeo de referência", color = neon) }
        Text(if (animationVideoUri == null) "Aguardando vídeo" else "Vídeo: $animationVideoName", color = if (animationVideoUri == null) muted else neon, fontSize = 12.sp)
       }
       if (needsAudio) {
        OutlinedButton(onClick = { audio.launch(arrayOf("audio/*")) }, enabled = !needsPhoto || animationPhotoUri != null, modifier = Modifier.fillMaxWidth()) { Text(if (feature == "Minha voz") "Escolher gravação de voz" else "2 • Escolher áudio", color = neon) }
        Text(if (animationAudioUri == null) "Nenhum áudio selecionado" else "Áudio: $animationAudioName", color = if (animationAudioUri == null) muted else neon, fontSize = 12.sp)
       }
       if (needsText) {
        OutlinedTextField(value = movementText, onValueChange = { movementText = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Descreva o movimento") }, placeholder = { Text("Ex.: sorrir, acenar e dançar") }, minLines = 3, colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = neon, focusedLabelColor = neon, cursorColor = neon))
       }
       Button(onClick = {
        when (feature) {
         "Animar fotografia" -> {
          val reference = animationVideoUri
          if (reference == null) message = "Escolha o vídeo de referência."
          else {
           processing = true
           message = "Analisando os movimentos do vídeo no próprio celular..."
           scope.launch {
            try {
             val sequence = withContext(Dispatchers.IO) {
              ReferenceMotionAnalyzer().use { analyzer -> analyzer.analyze(context, reference, 48) }
             }
             val detected = sequence.detectedFrames
             val total = sequence.frames.size
             message = if (detected >= 2) {
              "ANÁLISE REAL CONCLUÍDA: $detected de $total quadros com movimentos corporais detectados. Duração: \${sequence.durationMs / 1000}s. A foto foi selecionada; a transferência desses movimentos para a pessoa e a exportação MP4 são a próxima etapa do motor."
             } else {
              "O vídeo foi lido, mas só $detected de $total quadros tiveram corpo detectado. Tente um vídeo com a pessoa inteira visível, boa iluminação e menos cortes. Nenhum MP4 foi gerado."
             }
            } catch (e: Exception) {
             message = "Não foi possível analisar o vídeo: \${e.message ?: "formato não compatível ou arquivo inacessível"}"
            } finally { processing = false }
           }
          }
         }
         "Trocar rosto em vídeo" -> message = "Foto e vídeo selecionados. O motor de troca de rosto ainda não foi implementado; nenhum vídeo foi gerado."
         "Foto falando ou cantando" -> message = "Imagem e áudio selecionados. O motor de sincronização labial ainda não foi implementado; nenhum vídeo foi gerado."
         "Transformar em desenho" -> message = "Imagem selecionada. O filtro de desenho ainda não foi implementado."
         "Minha voz" -> message = "Áudio selecionado. A ferramenta de voz ainda não foi implementada."
         "Movimentação por texto" -> message = "Imagem e descrição selecionadas. O motor de animação por texto ainda não foi implementado; nenhum vídeo foi gerado."
        }
       }, enabled = ready && !processing, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = neon, contentColor = Color.Black)) {
        if (processing) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
        Text(if (processing) "ANALISANDO..." else when(feature) {
         "Transformar em desenho" -> "APLICAR ESTILO"
         "Minha voz" -> "USAR MINHA VOZ"
         "Movimentação por texto" -> "ANIMAR COM TEXTO"
         "Foto falando ou cantando" -> "ANIMAR COM ÁUDIO"
         "Trocar rosto em vídeo" -> "TROCAR ROSTO"
         else -> "TRANSFORMAR FOTO EM VÍDEO"
        })
       }
       Text(if (feature == "Animar fotografia") "Etapa 1: análise local dos movimentos do vídeo. A transferência para a foto e a renderização do MP4 serão etapas seguintes. Não usa serviço externo de IA." else "Esta ferramenta ainda não possui motor de processamento. Selecionar arquivos não cria o resultado.", color = muted, fontSize = 12.sp)
      }
     }
     "Criações" -> {
      Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
       Text("MINHAS CRIAÇÕES", color = neon, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
       if (selecting && selected.isNotEmpty()) TextButton(onClick = { library = library.map { if (it.id in selected) it.copy(deleted = true) else it }; selected = emptySet(); selecting = false; message = "Itens enviados para a lixeira." }) { Text("Lixeira (" + selected.size + ")", color = neon) }
      }
      val active = library.filter { !it.deleted }
      if (active.isEmpty()) Empty("Nenhuma criação ainda.")
      else LazyColumn { items(active, key = { it.id }) { item ->
       Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).background(panel, RoundedCornerShape(12.dp)).clickable {
        if (selecting) selected = if (item.id in selected) selected - item.id else selected + item.id
        else try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.uri), if (item.video) "video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Exception) { message = "Não foi possível abrir este arquivo." }
       }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (item.video) Icons.Default.Videocam else Icons.Default.Image, null, tint = neon); Spacer(Modifier.width(10.dp)); Text(item.name, color = Color.White, modifier = Modifier.weight(1f))
        IconButton(onClick = { if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) { pendingGalleryItem = item; galleryPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) } else saveToGallery(item) }) { Icon(Icons.Default.SaveAlt, "Salvar na galeria", tint = neon) }
        IconButton(onClick = { library = library.map { if (it.id == item.id) it.copy(deleted = true) else it }; selected = selected - item.id; message = "Item enviado para a lixeira." }) { Icon(Icons.Default.Delete, "Enviar para a lixeira", tint = neon) }
        if (selecting) Checkbox(item.id in selected, { selected = if (it) selected + item.id else selected - item.id }, colors = CheckboxDefaults.colors(checkedColor = neon))
       }
      } }
     }
     "Lixeira" -> {
      val trash = library.filter { it.deleted }
      Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
       Text("LIXEIRA", color = neon, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
       if (trash.isNotEmpty()) TextButton(onClick = { library = library.filterNot { it.deleted }; message = "Lixeira esvaziada." }) { Text("Esvaziar", color = neon) }
      }
      if (trash.isEmpty()) Empty("Lixeira vazia.")
      else LazyColumn { items(trash, key = { it.id }) { item ->
       Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).background(panel, RoundedCornerShape(12.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(item.name, color = Color.White, modifier = Modifier.weight(1f))
        IconButton(onClick = { library = library.map { if (it.id == item.id) it.copy(deleted = false) else it }; message = "Item restaurado." }) { Icon(Icons.Default.Restore, "Restaurar", tint = neon) }
        IconButton(onClick = { library = library.filterNot { it.id == item.id }; message = "Excluído permanentemente." }) { Icon(Icons.Default.DeleteForever, "Excluir", tint = Color.Red) }
       }
      } }
     }
     else -> Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text("CONFIGURAÇÕES", color = neon, fontWeight = FontWeight.Black, fontSize = 20.sp)
      Text("SIER CORP • SIER ANIMATE 1.0.0", color = Color.White)
      Text("Tema preto com amarelo neon. Planos Básico, Plus, Premium e licença vitalícia serão conectados ao sistema de contas e pagamentos.", color = muted)
      Text("Clonagem de rosto e voz exige consentimento.", color = neon)
     }
    }
    if (message.isNotBlank()) Text(message, color = neon, fontSize = 12.sp, modifier = Modifier.clickable { message = "" }.padding(8.dp))
   }
  }
 }
}

@Composable
private fun Empty(label: String) { Box(Modifier.fillMaxWidth().padding(top = 55.dp), contentAlignment = Alignment.Center) { Text(label, color = muted) } }
