package com.maarefa.ratbynews

import android.os.Bundle
import android.Manifest
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.URL
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ADMIN_UID = "DSWeq5pJSJRfmVd8c8waFKjuIif2"
private const val MEMBER_DOMAIN = "@members.maarefa-chat.com"
private val avatars = listOf("🙂","😀","😎","🌟","👑","🦋","🌹","⚡","🎓","💬")

class MainActivity : FragmentActivity() {
    fun authenticateWithBiometric(onSuccess: () -> Unit, onError: (String) -> Unit) {
        val manager = BiometricManager.from(this)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            onError("جهازك لا يحتوي على بصمة أو قفل شاشة متوافق.")
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onSuccess() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onError(errString.toString()) }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("قفل معرفة راتبي + الأخبار")
            .setSubtitle("أكد هويتك بالبصمة لفتح التطبيق")
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    override fun onStop() {
        getSharedPreferences("maarefa_security", Context.MODE_PRIVATE).edit()
            .putBoolean("needs_unlock", getSharedPreferences("maarefa_security", Context.MODE_PRIVATE).getBoolean("biometric_lock", false))
            .apply()
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirebaseApp.initializeApp(this)
        createMessageNotificationChannel()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 701)
        }
        setContent { MaarefaApp() }
    }
}


private const val MESSAGE_NOTIFICATION_CHANNEL = "maarefa_messages"

private fun createMessageNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            MESSAGE_NOTIFICATION_CHANNEL,
            "إشعارات الرسائل",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "تنبيهات الرسائل العامة والخاصة في معرفة راتبي + الأخبار" }
        val manager = FirebaseApp.getInstance().applicationContext
            .getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }
}

private fun showIncomingMessageNotification(context: Context, id: Int, title: String, body: String) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
    val pendingIntent = intent?.let {
        PendingIntent.getActivity(
            context, id, it,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    val notification = NotificationCompat.Builder(context, MESSAGE_NOTIFICATION_CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_email)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setAutoCancel(true)
        .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
        .build()
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.notify(id, notification)
}

private data class ChatMessage(
    val id: String, val uid: String, val name: String, val text: String,
    val avatar: String, val edited: Boolean, val replyName: String, val replyText: String,
    val createdAt: Date? = null, val photoData: String = ""
)
private data class Member(val id: String, val name: String, val phone: String, val avatar: String, val suspended: Boolean, val photoData: String = "")
private data class PrivateChat(val id: String, val name: String, val last: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaarefaApp() {
    val context = LocalContext.current
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseFirestore.getInstance() }
    var user by remember { mutableStateOf(auth.currentUser) }
    val securityPrefs = remember { context.getSharedPreferences("maarefa_security", Context.MODE_PRIVATE) }
    var biometricEnabled by remember { mutableStateOf(securityPrefs.getBoolean("biometric_lock", false)) }
    var locked by remember { mutableStateOf(user != null && securityPrefs.getBoolean("needs_unlock", false) && securityPrefs.getBoolean("biometric_lock", false)) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, biometricEnabled) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && biometricEnabled &&
                securityPrefs.getBoolean("needs_unlock", false) && auth.currentUser != null) locked = true
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var adminMode by remember { mutableStateOf(false) }
    var registerMode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(emptyList<ChatMessage>()) }
    var members by remember { mutableStateOf(emptyList<Member>()) }
    var privateChats by remember { mutableStateOf(emptyList<PrivateChat>()) }
    var privateMessages by remember { mutableStateOf(emptyList<ChatMessage>()) }
    var chatOpen by remember { mutableStateOf(false) }
    var suspended by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("chat") }
    var selectedPrivateId by remember { mutableStateOf("") }
    var selectedPrivateName by remember { mutableStateOf("") }
    var profileName by remember { mutableStateOf("") }
    var profileAvatar by remember { mutableStateOf("🙂") }
    var profilePhoto by remember { mutableStateOf("") }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val encoded = compressProfilePhoto(context, uri)
            if (encoded == null) status = "تعذر قراءة الصورة أو حجمها كبير."
            else {
                (if (user!!.uid == ADMIN_UID) db.document("settings/adminProfile") else db.document("members/${user!!.uid}"))
                    .set(mapOf("photoData" to encoded, "avatar" to profileAvatar), com.google.firebase.firestore.SetOptions.merge())
                    .addOnSuccessListener { profilePhoto = encoded; status = "تم حفظ الصورة الشخصية." }
                    .addOnFailureListener { status = "تعذر حفظ الصورة: ${it.localizedMessage}" }
            }
        }
    }
    val uiPrefs = remember { context.getSharedPreferences("maarefa_ui", Context.MODE_PRIVATE) }
    var dark by remember { mutableStateOf(uiPrefs.getBoolean("dark_mode", false)) }
    var dataSaver by remember { mutableStateOf(uiPrefs.getBoolean("data_saver", false)) }
    var themeChoice by remember { mutableStateOf(uiPrefs.getString("theme", "plum") ?: "plum") }
    var chatFilter by remember { mutableStateOf("all") }
    var typingUsers by remember { mutableStateOf(emptyList<String>()) }
    var showClearChatConfirm by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val uiScope = rememberCoroutineScope()
    var showAbout by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf("لم يتم فحص التحديثات بعد") }

    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ChatMessage?>(null) }
    var editText by remember { mutableStateOf("") }
    var replying by remember { mutableStateOf<ChatMessage?>(null) }
    var pinned by remember { mutableStateOf<Map<String, Any>?>(null) }
    val isAdmin = user?.uid == ADMIN_UID

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { user = it.currentUser }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    DisposableEffect(user?.uid, dataSaver) {
        val uid = user?.uid ?: return@DisposableEffect onDispose { }
        val settings = db.document("settings/chat").addSnapshotListener { snap, err ->
            if (err != null) status = "تعذر تحديث إعدادات الدردشة: ${err.localizedMessage}"
            else {
                chatOpen = snap?.getBoolean("isOpen") == true
                @Suppress("UNCHECKED_CAST")
                pinned = snap?.get("pinnedMessage") as? Map<String, Any>
            }
        }
        val profileRef = if (uid == ADMIN_UID) db.document("settings/adminProfile") else db.document("members/$uid")
        val profile = profileRef.addSnapshotListener { snap, err ->
            if (err != null) status = "تعذر قراءة الملف الشخصي."
            else {
                if (uid != ADMIN_UID) {
                    suspended = snap == null || !snap.exists() || snap.getBoolean("isSuspended") == true
                    profileName = snap?.getString("name") ?: ""
                    profileAvatar = snap?.getString("avatar") ?: "🙂"
                } else {
                    profileName = "المدير الرئيسي"
                    profileAvatar = snap?.getString("avatar") ?: "👑"
                }
                profilePhoto = snap?.getString("photoData") ?: ""
            }
        }
        var firstPublicSnapshot = true
        val publicMessages = db.collection("messages").orderBy("createdAt", Query.Direction.DESCENDING).limit(if (dataSaver) 50 else 100)
            .addSnapshotListener { snap, err ->
                if (err != null) status = "تعذر تحميل الرسائل: ${err.localizedMessage}"
                else if (snap != null) {
                    if (firstPublicSnapshot) firstPublicSnapshot = false
                    else snap.documentChanges.filter { it.type == com.google.firebase.firestore.DocumentChange.Type.ADDED }
                        .forEach { change ->
                            val incoming = change.document
                            if (incoming.getString("uid") != uid) {
                                showIncomingMessageNotification(
                                    context, incoming.id.hashCode(),
                                    incoming.getString("name") ?: "عضو",
                                    incoming.getString("text") ?: "وصلتك رسالة جديدة"
                                )
                            }
                        }
                    messages = snap.documents.reversed().map { d ->
                        ChatMessage(d.id, d.getString("uid") ?: "", d.getString("name") ?: "عضو",
                            d.getString("text") ?: "", d.getString("avatar") ?: "🙂",
                            d.contains("editedAt"), d.getString("replyToName") ?: "", d.getString("replyToText") ?: "", d.getTimestamp("createdAt")?.toDate(), d.getString("photoData") ?: "")
                    }
                }
            }
        val memberListener = if (uid == ADMIN_UID) db.collection("members").addSnapshotListener { snap, err ->
            if (err != null) status = "تعذر تحميل الأعضاء: ${err.localizedMessage}"
            else members = snap?.documents?.map { d ->
                Member(d.id, d.getString("name") ?: "عضو", d.getString("phone") ?: "",
                    d.getString("avatar") ?: "🙂", d.getBoolean("isSuspended") == true, d.getString("photoData") ?: "")
            }?.sortedBy { it.name } ?: emptyList()
        } else null
        val inbox = if (uid == ADMIN_UID) db.collection("privateChats").addSnapshotListener { snap, err ->
            if (err != null) status = "تعذر تحميل المراسلات الخاصة."
            else privateChats = snap?.documents?.map { d ->
                PrivateChat(d.id, d.getString("memberName") ?: "عضو", d.getString("lastMessage") ?: "ابدأ المحادثة")
            } ?: emptyList()
        } else null
        onDispose { settings.remove(); profile?.remove(); publicMessages.remove(); memberListener?.remove(); inbox?.remove() }
    }

    DisposableEffect(user?.uid) {
        val uid = user?.uid ?: return@DisposableEffect onDispose { }
        val typingListener = db.collection("settings").document("chat").collection("typing").whereEqualTo("typing", true).addSnapshotListener { snap, _ -> typingUsers = snap?.documents?.filter { it.id != uid }?.mapNotNull { it.getString("name") } ?: emptyList() }
        onDispose { typingListener.remove(); db.collection("settings").document("chat").collection("typing").document(uid).delete() }
    }

    DisposableEffect(selectedPrivateId, user?.uid, dataSaver) {
        if (selectedPrivateId.isBlank()) return@DisposableEffect onDispose { }
        val activeUser = user ?: return@DisposableEffect onDispose { }
        val currentUid = activeUser.uid
        var firstPrivateSnapshot = true
        val listener = db.collection("privateChats").document(selectedPrivateId).collection("messages")
            .orderBy("createdAt", Query.Direction.ASCENDING).limit(if (dataSaver) 100 else 200)
            .addSnapshotListener { snap, err ->
                if (err != null) status = "تعذر تحميل الرسائل الخاصة: ${err.localizedMessage}"
                else if (snap != null) {
                    if (firstPrivateSnapshot) firstPrivateSnapshot = false
                    else snap.documentChanges.filter { it.type == com.google.firebase.firestore.DocumentChange.Type.ADDED }
                        .forEach { change ->
                            val incoming = change.document
                            if (incoming.getString("uid") != currentUid) {
                                showIncomingMessageNotification(
                                    context, incoming.id.hashCode(),
                                    "رسالة خاصة من ${incoming.getString("name") ?: "المدير"}",
                                    incoming.getString("text") ?: "وصلتك رسالة خاصة"
                                )
                            }
                        }
                    privateMessages = snap.documents.map { d ->
                        ChatMessage(d.id, d.getString("uid") ?: "", d.getString("name") ?: "عضو",
                            d.getString("text") ?: "", d.getString("avatar") ?: "🙂",
                            false, "", "", d.getTimestamp("createdAt")?.toDate(), d.getString("photoData") ?: "")
                    }
                }
            }
        onDispose { listener.remove() }
    }

    val themePrimary = when (themeChoice) { "blue" -> Color(0xFF246BCE); "purple" -> Color(0xFF7952B8); "orange" -> Color(0xFFB96A24); "green" -> Color(0xFF167A4A); "teal" -> Color(0xFF087F8C); "gold" -> Color(0xFF9A7225); else -> Color(0xFF351B38) }
    val appShapes = Shapes(small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = themePrimary, secondary = Color(0xFFD7B45A), background = Color(0xFF17131A), surface = Color(0xFF241E27)) else lightColorScheme(primary = themePrimary, secondary = Color(0xFFC49A35), background = Color(0xFFF6F2ED), surface = Color.White), shapes = appShapes) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (locked && user != null) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Lock, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    Text("التطبيق مقفل", style = MaterialTheme.typography.headlineSmall)
                    Text("استخدم البصمة أو قفل شاشة الهاتف للمتابعة.")
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = {
                        (context as? MainActivity)?.authenticateWithBiometric(
                            onSuccess = { securityPrefs.edit().putBoolean("needs_unlock", false).apply(); locked = false },
                            onError = { status = it }
                        )
                    }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Fingerprint, null); Text("فتح بالبصمة") }
                    if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { auth.signOut(); locked = false; securityPrefs.edit().putBoolean("needs_unlock", false).apply() }) { Text("تسجيل الخروج") }
                }
            } else if (user == null) {
                // Premium Arabic RTL sign-in experience; existing Firebase authentication remains unchanged.
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(12.dp))
                    Card(
                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        shape = RoundedCornerShape(30.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            BrandLogo(92.dp)
                            Spacer(Modifier.height(14.dp))
                            Text("معرفة راتبي + الأخبار", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.height(4.dp))
                            Text("مرحباً بك مجدداً", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("مجتمعك لمتابعة الأخبار والتواصل", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Card(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(!adminMode && !registerMode, { adminMode = false; registerMode = false }, label = { Text("دخول عضو") })
                                FilterChip(registerMode, { adminMode = false; registerMode = true }, label = { Text("حساب جديد") })
                                FilterChip(adminMode, { adminMode = true; registerMode = false }, label = { Text("المدير") })
                            }
                            if (registerMode) Field(name, { name = it }, "الاسم الكامل")
                            if (adminMode) Field(email, { email = it }, "البريد الإلكتروني")
                            else Field(phone, { phone = it }, "رقم الهاتف", KeyboardType.Phone)
                            OutlinedTextField(password, { password = it }, label = { Text("الرقم السري") }, leadingIcon = { Icon(Icons.Default.Lock, null) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), singleLine = true)
                            Button(modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(28.dp), onClick = {
                                val clean = phone.filter(Char::isDigit)
                                if (password.length < 6 || (!adminMode && clean.length < 7) || (registerMode && name.trim().length < 2) || (adminMode && email.isBlank())) {
                                    status = "تحقق من البيانات؛ الرقم السري 6 خانات على الأقل."
                                } else {
                                    val task = if (adminMode) auth.signInWithEmailAndPassword(email.trim(), password)
                                    else if (registerMode) auth.createUserWithEmailAndPassword("member.$clean$MEMBER_DOMAIN", password)
                                    else auth.signInWithEmailAndPassword("member.$clean$MEMBER_DOMAIN", password)
                                    task.addOnSuccessListener { result ->
                                        if (registerMode && result.user != null) {
                                            db.document("members/${result.user!!.uid}").set(mapOf(
                                                "name" to name.trim(), "phone" to clean, "avatar" to "🙂", "photoData" to "",
                                                "createdAt" to FieldValue.serverTimestamp(), "role" to "member", "isSuspended" to false
                                            )).addOnFailureListener { status = "تعذر حفظ الملف: ${it.localizedMessage}" }
                                        }
                                    }.addOnFailureListener { status = "تعذر تسجيل الدخول: ${it.localizedMessage}" }
                                }
                            }) { Text(if (registerMode) "إنشاء الحساب" else "تسجيل الدخول", style = MaterialTheme.typography.titleMedium) }
                            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    if (biometricEnabled) {
                        Text("الدخول السريع", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = {
                            (context as? MainActivity)?.authenticateWithBiometric(
                                onSuccess = { locked = false; securityPrefs.edit().putBoolean("needs_unlock", false).apply() },
                                onError = { status = it }
                            )
                        }, modifier = Modifier.size(64.dp)) { Icon(Icons.Default.Fingerprint, "الدخول بالبصمة", modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("انضم إلى مجتمع معرفة راتبي + الأخبار", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://whatsapp.com/channel/0029Vb6ouc3K5cDANJVzcH2R"))) }) {
                            Icon(Icons.Default.Campaign, null); Text("قناة واتساب")
                        }
                        TextButton(onClick = { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://maarefa-ratby-news-7e9a9.web.app/"))) }) {
                            Icon(Icons.Default.Language, null); Text("الموقع")
                        }
                    }
                    Text("معرفة راتبي + الأخبار", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet {
                            Card(
                                Modifier.fillMaxWidth().padding(12.dp),
                                shape = RoundedCornerShape(26.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 22.dp, horizontal = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    ProfilePhoto(profilePhoto, profileAvatar, 88)
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        if (isAdmin) "المدير الرئيسي" else profileName.ifBlank { "عضو" },
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        if (isAdmin) "إدارة مجتمع معرفة راتبي + الأخبار" else "مرحباً بك في مجتمعنا",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text("معرفة راتبي + الأخبار", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                            NavigationDrawerItem(label = { Text("الإشعارات") }, selected = false, icon = { Icon(Icons.Default.Notifications, null) }, onClick = { showNotifications = true; uiScope.launch { drawerState.close() } })
                            NavigationDrawerItem(label = { Text("عن التطبيق") }, selected = false, icon = { Icon(Icons.Default.Info, null) }, onClick = { showAbout = true; uiScope.launch { drawerState.close() } })
                            NavigationDrawerItem(label = { Text("تحديث التطبيق") }, selected = false, icon = { Icon(Icons.Default.SystemUpdate, null) }, onClick = {
                                uiScope.launch {
                                    drawerState.close()
                                    updateStatus = "جارٍ البحث عن تحديث..."
                                    try {
                                        val release = withContext(Dispatchers.IO) { fetchLatestAppRelease() }
                                        val currentCode = if (Build.VERSION.SDK_INT >= 28) context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode else context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toLong()
                                        if (release.first <= currentCode) updateStatus = "تطبيقك محدّث بالفعل."
                                        else if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                                            updateStatus = "اسمح بتثبيت التطبيقات من هذا المصدر، ثم ارجع واضغط تحديث التطبيق مرة أخرى."
                                            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                                        } else {
                                            val request = DownloadManager.Request(Uri.parse(release.second))
                                                .setTitle("تحديث معرفة راتبي + الأخبار")
                                                .setDescription("جارٍ تنزيل الإصدار الجديد")
                                                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "maarefa-ratby-news-update.apk")
                                            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                            val downloadId = manager.enqueue(request)
                                            updateStatus = "بدأ تنزيل التحديث. سيظهر إشعار عند اكتماله."
                                            val receiver = object : BroadcastReceiver() {
                                                override fun onReceive(ctx: Context?, intent: android.content.Intent?) {
                                                    if (intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != downloadId) return
                                                    try { context.unregisterReceiver(this) } catch (_: Exception) {}
                                                    try {
                                                        val query = DownloadManager.Query().setFilterById(downloadId)
                                                        val successful = manager.query(query).use { cursor ->
                                                            cursor.moveToFirst() && cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
                                                        }
                                                        if (!successful) throw IllegalStateException("فشل تنزيل ملف التحديث")
                                                        val apkFile = java.io.File(context.cacheDir, "maarefa-ratby-news-update.apk")
                                                        manager.openDownloadedFile(downloadId).use { descriptor ->
                                                            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                                                                apkFile.outputStream().use { output -> input.copyTo(output) }
                                                            }
                                                        }
                                                        val apkUri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
                                                        val installIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                                            setDataAndType(apkUri, "application/vnd.android.package-archive")
                                                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(installIntent)
                                                    } catch (installError: Exception) {
                                                        updateStatus = "اكتمل التنزيل، لكن تعذر فتح التثبيت: ${installError.localizedMessage ?: "أعد المحاولة"}"
                                                    }
                                                }
                                            }
                                            androidx.core.content.ContextCompat.registerReceiver(context, receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
                                        }
                                    } catch (e: Exception) { updateStatus = "تعذر فحص التحديث: ${e.localizedMessage ?: "تحقق من الإنترنت"}" }
                                }
                            })
                            NavigationDrawerItem(label = { Text("الإعدادات") }, selected = tab == "settings", icon = { Icon(Icons.Default.Settings, null) }, onClick = { tab = "settings"; uiScope.launch { drawerState.close() } })
                            NavigationDrawerItem(label = { Text("تسجيل الخروج") }, selected = false, icon = { Icon(Icons.Default.Logout, null) }, onClick = { auth.signOut(); tab = "chat"; selectedPrivateId = ""; uiScope.launch { drawerState.close() } })
                        }
                    }
                ) {
                Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))))) {
                    TopAppBar(
                        modifier = Modifier.shadow(8.dp),
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
                        navigationIcon = { IconButton(onClick = { uiScope.launch { drawerState.open() } }) { Icon(Icons.Default.Menu, contentDescription = "القائمة") } },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BrandLogo(38.dp)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text("معرفة راتبي + الأخبار")
                                    Text(if (isAdmin) "لوحة المدير الرئيسي" else "مرحباً ${profileName.ifBlank { "بك" }}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        },
                        actions = { IconButton(onClick = { dark = !dark; uiPrefs.edit().putBoolean("dark_mode", dark).apply() }) { Icon(if (dark) Icons.Default.LightMode else Icons.Default.DarkMode, "المظهر") }; IconButton(onClick = { auth.signOut(); tab = "chat"; selectedPrivateId = "" }) { Icon(Icons.Default.Logout, "خروج") } }
                    )
                    NavigationBar(
                        modifier = Modifier.shadow(12.dp),
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        tonalElevation = 10.dp
                    ) {
                        NavigationBarItem(
                            selected = tab == "chat",
                            onClick = { tab = "chat" },
                            icon = { Icon(Icons.Default.Chat, contentDescription = "الدردشة") },
                            label = { Text("الدردشة") },
                            alwaysShowLabel = true
                        )
                        if (isAdmin) NavigationBarItem(
                            selected = tab == "members",
                            onClick = { tab = "members" },
                            icon = { Icon(Icons.Default.Groups, contentDescription = "الأعضاء") },
                            label = { Text("الأعضاء") },
                            alwaysShowLabel = true
                        )
                        NavigationBarItem(
                            selected = tab == "private",
                            onClick = { tab = "private"; if (!isAdmin) openPrivate(db, user!!.uid, profileName, { selectedPrivateId = it; selectedPrivateName = "مدير القناة" }, { status = it }) },
                            icon = { Icon(Icons.Default.Markunread, contentDescription = "الخاص") },
                            label = { Text("الخاص") },
                            alwaysShowLabel = true
                        )
                        NavigationBarItem(
                            selected = tab == "profile",
                            onClick = { tab = "profile" },
                            icon = { Icon(Icons.Default.Person, contentDescription = "ملفي") },
                            label = { Text("ملفي") },
                            alwaysShowLabel = true
                        )
                        NavigationBarItem(
                            selected = tab == "settings",
                            onClick = { tab = "settings" },
                            icon = { Icon(Icons.Default.Settings, contentDescription = "الإعدادات") },
                            label = { Text("الإعدادات") },
                            alwaysShowLabel = true
                        )
                    }
                    if (status.isNotBlank()) Text(status, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    when (tab) {
                        "chat" -> {
                            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).animateContentSize()) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(if (chatOpen) "حالة الدردشة: مفتوحة" else "حالة الدردشة: مغلقة", color = if (chatOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                    if (isAdmin) TextButton(onClick = {
                                        db.document("settings/chat").set(mapOf("isOpen" to !chatOpen), com.google.firebase.firestore.SetOptions.merge())
                                            .addOnFailureListener { status = "تعذر تغيير الحالة: ${it.localizedMessage}" }
                                    }) { Text(if (chatOpen) "إغلاق للجميع" else "فتح للجميع") }
                                }
                                pinned?.let { p ->
                                    Card(Modifier.fillMaxWidth().padding(bottom = 6.dp), elevation = CardDefaults.cardElevation(defaultElevation = 7.dp)) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) { Text("📌 إعلان مثبت", color = MaterialTheme.colorScheme.primary); Text(p["text"]?.toString() ?: "") }
                                            if (isAdmin) IconButton(onClick = { db.document("settings/chat").update("pinnedMessage", null).addOnFailureListener { status = it.localizedMessage ?: "خطأ" } }) { Icon(Icons.Default.Close, "إلغاء التثبيت") }
                                        }
                                    }
                                }
                                if (isAdmin) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { showClearChatConfirm = true }) { Icon(Icons.Default.DeleteSweep, null); Text("مسح كامل الدردشة") } }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(chatFilter == "all", { chatFilter = "all" }, label = { Text("الكل") })
                                    FilterChip(chatFilter == "pinned", { chatFilter = "pinned" }, label = { Text("المثبتة") })
                                    FilterChip(chatFilter == "mine", { chatFilter = "mine" }, label = { Text("رسائلي") })
                                }
                                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("بحث في الرسائل") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
                                if (typingUsers.isNotEmpty()) Text("${typingUsers.joinToString("، ")} يكتب الآن...", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val shown = messages.filter { msg -> (search.isBlank() || msg.text.contains(search, true) || msg.name.contains(search, true)) && (chatFilter == "all" || (chatFilter == "pinned" && pinned?.get("id") == msg.id) || (chatFilter == "mine" && msg.uid == user?.uid)) }
                                    items(shown, key = { it.id }) { msg ->
                                        MessageCard(msg, isAdmin || msg.uid == user?.uid, isAdmin, onReply = { replying = msg }, onEdit = { editing = msg; editText = msg.text }, db = db, currentUid = user?.uid ?: "", publicChat = true,
                                            onDelete = { db.collection("messages").document(msg.id).delete().addOnFailureListener { status = it.localizedMessage ?: "تعذر الحذف" } },
                                            onPin = { db.document("settings/chat").set(mapOf("pinnedMessage" to mapOf("id" to msg.id, "text" to msg.text, "name" to msg.name, "pinnedAt" to FieldValue.serverTimestamp())), com.google.firebase.firestore.SetOptions.merge()).addOnFailureListener { status = it.localizedMessage ?: "تعذر التثبيت" } })
                                    }
                                }
                                if (!isAdmin && suspended) Text("حسابك معلّق من الإدارة، لا يمكنك إرسال الرسائل.", color = MaterialTheme.colorScheme.error)
                                replying?.let { r ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("رد على ${r.name}: ${r.text.take(55)}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                        IconButton(onClick = { replying = null }) { Icon(Icons.Default.Close, "إلغاء الرد") }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(draft, { value ->
                                        val wasBlank = draft.isBlank(); draft = value
                                        val typingRef = db.collection("settings").document("chat").collection("typing").document(user!!.uid)
                                        if (value.isNotBlank() && wasBlank) typingRef.set(mapOf("uid" to user!!.uid, "name" to if (isAdmin) "المدير" else profileName, "typing" to true, "updatedAt" to FieldValue.serverTimestamp()))
                                        if (value.isBlank()) typingRef.delete()
                                    }, Modifier.weight(1f), placeholder = { Text("اكتب رسالتك") }, enabled = (isAdmin || (chatOpen && !suspended)), maxLines = 4, shape = RoundedCornerShape(26.dp))
                                    IconButton(enabled = draft.isNotBlank() && (isAdmin || (chatOpen && !suspended)), onClick = {
                                        val msgText = draft.trim()
                                        val uid = user!!.uid
                                        val profileRef = db.document("members/$uid")
                                        val send: (String, String) -> Unit = { sender, avatar ->
                                            val data = mutableMapOf<String, Any>("text" to msgText, "name" to sender, "avatar" to avatar, "uid" to uid, "createdAt" to FieldValue.serverTimestamp())
                                            if (profilePhoto.isNotBlank()) data["photoData"] = profilePhoto
                                            replying?.let { data["replyToName"] = it.name; data["replyToText"] = it.text; data["replyToId"] = it.id }
                                            db.collection("messages").add(data).addOnSuccessListener { draft = ""; replying = null; db.collection("settings").document("chat").collection("typing").document(uid).delete() }.addOnFailureListener { status = "تعذر الإرسال: ${it.localizedMessage}" }
                                        }
                                        if (isAdmin) send("المدير الرئيسي", profileAvatar) else profileRef.get().addOnSuccessListener { p -> send(p.getString("name") ?: "عضو", p.getString("avatar") ?: "🙂") }.addOnFailureListener { status = it.localizedMessage ?: "تعذر قراءة الملف" }
                                    }) { Icon(Icons.Default.Send, "إرسال") }
                                }
                            }
                        }
                        "members" -> {
                            Column(Modifier.fillMaxSize().padding(12.dp)) {
                                Text("إدارة المشتركين", style = MaterialTheme.typography.titleLarge)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatCard("إجمالي", members.size.toString(), Modifier.weight(1f))
                                    StatCard("مفعّلون", members.count { !it.suspended }.toString(), Modifier.weight(1f))
                                    StatCard("معلّقون", members.count { it.suspended }.toString(), Modifier.weight(1f))
                                }
                                var memberSearch by remember { mutableStateOf("") }
                                OutlinedTextField(memberSearch, { memberSearch = it }, Modifier.fillMaxWidth(), label = { Text("بحث بالاسم أو الهاتف") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
                                LazyColumn {
                                    items(members.filter { it.name.contains(memberSearch, true) || it.phone.contains(memberSearch) }, key = { it.id }) { m ->
                                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).animateContentSize(), elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)) {
                                            Column(Modifier.padding(10.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) { ProfilePhoto(m.photoData, m.avatar, 42); Text("  ${m.name}", style = MaterialTheme.typography.titleMedium) }
                                                Text("الهاتف: ${m.phone}")
                                                Text(if (m.suspended) "الحالة: معلّق" else "الحالة: نشط", color = if (m.suspended) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    OutlinedButton(onClick = { db.document("members/${m.id}").update("isSuspended", !m.suspended).addOnFailureListener { status = it.localizedMessage ?: "تعذر التحديث" } }) { Text(if (m.suspended) "إعادة التفعيل" else "تعليق") }
                                                    Button(onClick = { openPrivate(db, m.id, m.name, { selectedPrivateId = it; selectedPrivateName = m.name; tab = "private" }, { status = it }) }) { Icon(Icons.Default.Send, null); Text("مراسلة") }
                                                    TextButton(onClick = { status = "لحذف سجل العضو، استخدم زر الحذف بعد التأكيد."; /* deletion is deliberately not exposed here */ }) { Text("تفاصيل") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        "private" -> {
                            Column(Modifier.fillMaxSize().padding(12.dp)) {
                                if (isAdmin && selectedPrivateId.isBlank()) {
                                    Text("المراسلات الخاصة", style = MaterialTheme.typography.titleLarge)
                                    Text("اختر عضواً لفتح محادثته مع المدير.")
                                    LazyColumn {
                                        items(privateChats, key = { it.id }) { c ->
                                            ListItem(headlineContent = { Text(c.name) }, supportingContent = { Text(c.last) }, leadingContent = { Icon(Icons.Default.Person, null) }, modifier = Modifier.clickable { selectedPrivateId = c.id; selectedPrivateName = c.name })
                                            HorizontalDivider()
                                        }
                                        items(members.filter { m -> privateChats.none { it.id == m.id } }, key = { it.id }) { m ->
                                            ListItem(headlineContent = { Text(m.name) }, supportingContent = { Text("بدء محادثة خاصة") }, leadingContent = { Icon(Icons.Default.PersonAdd, null) }, modifier = Modifier.clickable { openPrivate(db, m.id, m.name, { selectedPrivateId = it; selectedPrivateName = m.name }, { status = it }) })
                                        }
                                    }
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isAdmin) IconButton(onClick = { selectedPrivateId = "" }) { Icon(Icons.Default.ArrowBack, "رجوع") }
                                        Column { Text(if (isAdmin) "محادثة مع $selectedPrivateName" else "مراسلة مدير القناة", style = MaterialTheme.typography.titleMedium); Text("محادثة خاصة بين العضو والمدير فقط.", style = MaterialTheme.typography.labelSmall) }
                                    }
                                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                                        items(privateMessages, key = { it.id }) { msg -> MessageCard(msg, false, false, {}, {}, {}, {}, db, user?.uid ?: "", false) }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("رسالة خاصة") }, maxLines = 3, enabled = !suspended || isAdmin)
                                        IconButton(enabled = draft.isNotBlank() && (!suspended || isAdmin), onClick = {
                                            val uid = user!!.uid
                                            val sendPrivate: (String, String) -> Unit = { sender, avatar ->
                                                val ref = db.collection("privateChats").document(selectedPrivateId)
                                                ref.collection("messages").add(mapOf("text" to draft.trim(), "uid" to uid, "name" to sender, "avatar" to avatar, "photoData" to profilePhoto, "createdAt" to FieldValue.serverTimestamp()))
                                                    .addOnSuccessListener {
                                                        ref.set(mapOf("memberId" to selectedPrivateId, "memberName" to if (isAdmin) selectedPrivateName else profileName, "adminUid" to ADMIN_UID, "lastMessage" to draft.trim(), "lastSenderUid" to uid, "updatedAt" to FieldValue.serverTimestamp()), com.google.firebase.firestore.SetOptions.merge())
                                                        draft = ""
                                                    }.addOnFailureListener { status = "تعذر إرسال الخاص: ${it.localizedMessage}" }
                                            }
                                            if (isAdmin) sendPrivate("المدير الرئيسي", profileAvatar) else sendPrivate(profileName.ifBlank { "عضو" }, profileAvatar)
                                        }) { Icon(Icons.Default.Send, "إرسال") }
                                    }
                                }
                            }
                        }
                        "settings" -> {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                                Card(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(24.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(18.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Tune, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                        Spacer(Modifier.width(14.dp))
                                        Column {
                                            Text("إعدادات التطبيق", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                            Text("خصص المظهر والبيانات والحماية.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                                Card(Modifier.fillMaxWidth().animateContentSize(), elevation = CardDefaults.cardElevation(defaultElevation = 7.dp)) {
                                    Column(Modifier.padding(16.dp)) {
                                        Text("المظهر", style = MaterialTheme.typography.titleMedium)
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                            Column(Modifier.weight(1f)) {
                                                Text("الوضع الليلي")
                                                Text("حفظ اختيارك على هذا الجهاز.", style = MaterialTheme.typography.bodySmall)
                                            }
                                            Switch(checked = dark, onCheckedChange = { dark = it; uiPrefs.edit().putBoolean("dark_mode", it).apply() })
                                        }
                                        Divider(Modifier.padding(vertical = 10.dp))
                                        Text("ألوان التطبيق", style = MaterialTheme.typography.titleSmall)
                                        Row(
                                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            listOf("plum" to "خمري", "green" to "أخضر", "blue" to "أزرق", "purple" to "بنفسجي", "orange" to "برتقالي", "teal" to "فيروزي", "gold" to "ذهبي").forEach { (key, label) ->
                                                FilterChip(
                                                    selected = themeChoice == key,
                                                    onClick = { themeChoice = key; uiPrefs.edit().putString("theme", key).apply() },
                                                    label = { Text(label) }
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp)) {
                                        Text("البيانات والأداء", style = MaterialTheme.typography.titleMedium)
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                            Column(Modifier.weight(1f)) {
                                                Text("توفير استهلاك الإنترنت")
                                                Text("تحميل عدد أقل من الرسائل في كل مرة لتقليل البيانات.", style = MaterialTheme.typography.bodySmall)
                                            }
                                            Switch(checked = dataSaver, onCheckedChange = { dataSaver = it; uiPrefs.edit().putBoolean("data_saver", it).apply() })
                                        }
                                        Text("تستخدم المحادثات تخزين Firestore المحلي المتاح على الجهاز لتسريع إعادة فتح البيانات التي سبق تحميلها.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp)) {
                                        Text("اللغة والاتجاه", style = MaterialTheme.typography.titleMedium)
                                        Text("واجهة التطبيق مضبوطة للغة العربية واتجاه الكتابة من اليمين إلى اليسار.", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                OutlinedButton(onClick = { dark = false; themeChoice = "green"; dataSaver = false; uiPrefs.edit().putBoolean("dark_mode", false).putString("theme", "green").putBoolean("data_saver", false).apply() }, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Default.RestartAlt, null); Text("إعادة ضبط إعدادات المظهر")
                                }
                            }
                        }
                        "profile" -> {
                            Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("الملف الشخصي", style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.height(12.dp))
                                ProfilePhoto(profilePhoto, profileAvatar, 112)
                                 if (isAdmin) {
                                     Text("المدير الرئيسي")
                                     Text("يمكنك تغيير صورتك الشخصية، واسم المدير ثابت.")
                                     Button(onClick = { photoPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) { Text("اختيار صورة من الهاتف") }
                                     if (profilePhoto.isNotBlank()) TextButton(onClick = {
                                         db.document("settings/adminProfile").set(mapOf("photoData" to "", "avatar" to profileAvatar), com.google.firebase.firestore.SetOptions.merge())
                                             .addOnSuccessListener { profilePhoto = ""; status = "تم حذف الصورة الشخصية." }
                                             .addOnFailureListener { status = "تعذر حذف الصورة: ${it.localizedMessage}" }
                                     }) { Text("إزالة الصورة") }
                                     Text("أو اختر رمزاً")
                                     Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                         avatars.take(5).forEach { a -> FilterChip(profileAvatar == a, { profileAvatar = a }, label = { Text(a) }) }
                                     }
                                     Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                         avatars.drop(5).forEach { a -> FilterChip(profileAvatar == a, { profileAvatar = a }, label = { Text(a) }) }
                                     }
                                     Button(onClick = {
                                         db.document("settings/adminProfile").set(mapOf("avatar" to profileAvatar, "photoData" to profilePhoto), com.google.firebase.firestore.SetOptions.merge())
                                             .addOnSuccessListener { status = "تم تحديث الملف الشخصي." }
                                             .addOnFailureListener { status = "تعذر الحفظ: ${it.localizedMessage}" }
                                     }, modifier = Modifier.fillMaxWidth()) { Text("حفظ الصورة والرمز") }
                                 } else {
                                     OutlinedTextField(profileName, { profileName = it }, Modifier.fillMaxWidth(), label = { Text("الاسم") })
                                     Spacer(Modifier.height(10.dp))
                                     Button(onClick = { photoPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) { Text("اختيار صورة من الهاتف") }
                                     if (profilePhoto.isNotBlank()) TextButton(onClick = {
                                         db.document("members/${user!!.uid}").update("photoData", "").addOnSuccessListener { profilePhoto = ""; status = "تم حذف الصورة الشخصية." }.addOnFailureListener { status = it.localizedMessage ?: "تعذر حذف الصورة" }
                                     }) { Text("إزالة الصورة") }
                                     Text("أو اختر رمزاً")
                                     Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                         avatars.take(5).forEach { a -> FilterChip(profileAvatar == a, { profileAvatar = a }, label = { Text(a) }) }
                                     }
                                     Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                         avatars.drop(5).forEach { a -> FilterChip(profileAvatar == a, { profileAvatar = a }, label = { Text(a) }) }
                                     }
                                     Text("رقم الهاتف لا يمكن تغييره من التطبيق.", style = MaterialTheme.typography.bodySmall)
                                     Button(onClick = {
                                         if (profileName.trim().length !in 2..50) status = "الاسم يجب أن يكون من حرفين إلى 50 حرفاً."
                                         else db.document("members/${user!!.uid}").update(mapOf("name" to profileName.trim(), "avatar" to profileAvatar, "photoData" to profilePhoto)).addOnSuccessListener { status = "تم تحديث الملف الشخصي." }.addOnFailureListener { status = "تعذر الحفظ: ${it.localizedMessage}" }
                                     }, modifier = Modifier.fillMaxWidth()) { Text("حفظ التغييرات") }
                                 }
Spacer(Modifier.height(20.dp))
                                Divider(Modifier.padding(vertical = 12.dp))
                                Text("الحماية والخصوصية", style = MaterialTheme.typography.titleMedium)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) {
                                        Text("قفل التطبيق بالبصمة")
                                        Text("يتطلب بصمة أو قفل شاشة مدعوماً من الهاتف.", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Switch(checked = biometricEnabled, onCheckedChange = { enabled ->
                                        if (!enabled) {
                                            biometricEnabled = false
                                            securityPrefs.edit().putBoolean("biometric_lock", false).putBoolean("needs_unlock", false).apply()
                                        } else {
                                            (context as? MainActivity)?.authenticateWithBiometric(
                                                onSuccess = {
                                                    biometricEnabled = true
                                                    securityPrefs.edit().putBoolean("biometric_lock", true).putBoolean("needs_unlock", false).apply()
                                                    status = "تم تفعيل قفل التطبيق."
                                                },
                                                onError = { status = it }
                                            )
                                        }
                                    })
                                }
                                Text("إدارة الجلسة الحالية", style = MaterialTheme.typography.titleMedium)
                                Text("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL}", style = MaterialTheme.typography.bodySmall)
                                Text("النظام: Android ${Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodySmall)
                                Text("الحساب: ${user?.email ?: "حساب عضو"}", style = MaterialTheme.typography.bodySmall)
                                Text("الجلسة المسجلة على هذا الجهاز فقط. لا تعرض هذه الصفحة جلسات الأجهزة الأخرى.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onClick = {
                                    auth.signOut()
                                    selectedPrivateId = ""
                                    tab = "chat"
                                    locked = false
                                    securityPrefs.edit().putBoolean("needs_unlock", false).apply()
                                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Logout, null); Text("تسجيل الخروج من هذا الجهاز") }
                                Text("يمكنك تغيير المظهر والألوان من صفحة الإعدادات.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                }
            }
        }
    }
    }

    if (showAbout) AlertDialog(onDismissRequest = { showAbout = false }, title = { Text("عن التطبيق") }, text = { Text("معرفة راتبي + الأخبار\\nالإصدار 1.10.1\\nتطبيق للتواصل ومتابعة أخبار المجتمع.\\nالموقع: maarefa-ratby-news-7e9a9.web.app") }, confirmButton = { TextButton(onClick = { showAbout = false }) { Text("حسناً") } })
    if (showNotifications) AlertDialog(onDismissRequest = { showNotifications = false }, title = { Text("الإشعارات") }, text = { Text("ستظهر هنا تنبيهات التطبيق. إشعارات الرسائل الحالية تعمل عند اتصال التطبيق بقاعدة البيانات؛ إشعارات الدفع عند إغلاق التطبيق تحتاج إعداد خدمة منفصلة.") }, confirmButton = { TextButton(onClick = { showNotifications = false }) { Text("إغلاق") } })
    if (updateStatus.isNotBlank() && updateStatus != "لم يتم فحص التحديثات بعد") AlertDialog(onDismissRequest = { updateStatus = "لم يتم فحص التحديثات بعد" }, title = { Text("تحديث التطبيق") }, text = { Text(updateStatus) }, confirmButton = { TextButton(onClick = { updateStatus = "لم يتم فحص التحديثات بعد" }) { Text("حسناً") } })

    if (showClearChatConfirm) {
        AlertDialog(onDismissRequest = { showClearChatConfirm = false }, title = { Text("مسح كامل الدردشة؟") }, text = { Text("سيتم حذف جميع رسائل الدردشة العامة نهائياً. لن تُحذف حسابات الأعضاء أو المحادثات الخاصة. لا يمكن التراجع عن هذا الإجراء.") }, confirmButton = { TextButton(onClick = { showClearChatConfirm = false; clearPublicChat(db, { status = "تم مسح رسائل الدردشة العامة بالكامل." }, { status = "تعذر إكمال المسح: " + it }) }) { Text("تأكيد المسح", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onClick = { showClearChatConfirm = false }) { Text("إلغاء") } })
    }

    if (editing != null) {
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("تعديل الرسالة") },
            text = { OutlinedTextField(editText, { editText = it }, label = { Text("نص الرسالة") }) },
            confirmButton = { TextButton(onClick = {
                val item = editing!!
                if (editText.trim().isBlank()) status = "لا يمكن حفظ رسالة فارغة."
                else db.collection("messages").document(item.id).update(mapOf("text" to editText.trim(), "editedAt" to FieldValue.serverTimestamp())).addOnFailureListener { status = it.localizedMessage ?: "تعذر التعديل" }
                editing = null
            }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("إلغاء") } })
    }
}

private suspend fun fetchLatestAppRelease(): Pair<Long, String> = withContext(Dispatchers.IO) {
    val url = URL("https://api.github.com/repos/abdr1122331-cpu/maarefa-ratby-news/releases?per_page=30")
    val connection = (url.openConnection() as java.net.HttpURLConnection).apply {
        connectTimeout = 10000
        readTimeout = 15000
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "MaarefaRatbyNews-Android")
    }
    try {
        val releases = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
        var bestCode = 0L
        var bestApk = ""
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft", false)) continue
            val versionCode = release.optString("body").lineSequence()
                .firstOrNull { it.trim().startsWith("versionCode=") }
                ?.substringAfter("=")?.trim()?.toLongOrNull() ?: 0L
            if (versionCode <= bestCode) continue
            val assets = release.optJSONArray("assets") ?: continue
            var apkUrl = ""
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                if (asset.optString("name").endsWith(".apk") &&
                    asset.optString("state") == "uploaded") {
                    apkUrl = asset.optString("browser_download_url")
                    break
                }
            }
            if (apkUrl.isNotBlank()) {
                bestCode = versionCode
                bestApk = apkUrl
            }
        }
        if (bestApk.isBlank() || bestCode <= 0L) {
            throw IllegalStateException("لم يتم العثور على إصدار APK صالح.")
        }
        bestCode to bestApk
    } finally { connection.disconnect() }
}

private fun clearPublicChat(db: FirebaseFirestore, onDone: () -> Unit, onError: (String) -> Unit) {
    fun deleteNextPage() {
        db.collection("messages").limit(100).get().addOnSuccessListener { snapshot ->
            if (snapshot.isEmpty) { onDone(); return@addOnSuccessListener }
            val childTasks = snapshot.documents.flatMap { doc ->
                listOf(doc.reference.collection("reactions").get(), doc.reference.collection("reads").get())
            }
            com.google.android.gms.tasks.Tasks.whenAllSuccess<com.google.firebase.firestore.QuerySnapshot>(childTasks)
                .addOnSuccessListener { childSnapshots ->
                    val batch = db.batch()
                    snapshot.documents.forEach { batch.delete(it.reference) }
                    childSnapshots.forEach { child -> child.documents.forEach { batch.delete(it.reference) } }
                    batch.commit().addOnSuccessListener { if (snapshot.size() < 100) onDone() else deleteNextPage() }
                        .addOnFailureListener { onError(it.localizedMessage ?: "فشل حذف مجموعة الرسائل") }
                }.addOnFailureListener { onError(it.localizedMessage ?: "تعذر تنظيف تفاعلات الرسائل") }
        }.addOnFailureListener { onError(it.localizedMessage ?: "تعذر قراءة الرسائل") }
    }
    deleteNextPage()
}

private fun formatMessageTime(date: Date): String = SimpleDateFormat("yyyy/MM/dd  hh:mm a", Locale.getDefault()).format(date)

@Composable
private fun BrandLogo(size: Dp) {
    val logo by produceState<Bitmap?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL("https://maarefa-ratby-news-7e9a9.web.app/logo.webp").openConnection().apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                connection.getInputStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(size)) {
        if (logo != null) {
            Image(bitmap = logo!!.asImageBitmap(), contentDescription = "شعار موقع معرفة راتبي + الأخبار",
                modifier = Modifier.fillMaxSize().padding(3.dp))
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.AccountBalance, contentDescription = "شعار معرفة راتبي + الأخبار",
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(size * 0.56f))
            }
        }
    }
}

@Composable
private fun Field(value: String, change: (String) -> Unit, label: String, type: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(value, change, label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier.padding(vertical = 8.dp)) { Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(value, style = MaterialTheme.typography.titleLarge); Text(label, style = MaterialTheme.typography.labelSmall) } }
}

@Composable
private fun MessageCard(
    msg: ChatMessage,
    canManage: Boolean,
    admin: Boolean,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPin: () -> Unit,
    db: FirebaseFirestore = FirebaseFirestore.getInstance(),
    currentUid: String = "",
    publicChat: Boolean = true
) {
    var reactionCounts by remember(msg.id) { mutableStateOf(emptyMap<String, Int>()) }
    var readCount by remember(msg.id) { mutableIntStateOf(0) }
    val isMine = msg.uid == currentUid

    DisposableEffect(msg.id, publicChat) {
        if (!publicChat) return@DisposableEffect onDispose { }
        val base = db.collection("messages").document(msg.id)
        val reactions = base.collection("reactions").addSnapshotListener { snap, _ ->
            reactionCounts = snap?.documents?.mapNotNull { it.getString("emoji") }?.groupingBy { it }?.eachCount() ?: emptyMap()
        }
        val reads = if (isMine || admin) base.collection("reads").addSnapshotListener { snap, _ ->
            readCount = snap?.size() ?: 0
        } else null
        if (!isMine && currentUid.isNotBlank()) {
            val receipt = base.collection("reads").document(currentUid)
            receipt.get().addOnSuccessListener {
                if (!it.exists()) receipt.set(mapOf("uid" to currentUid, "readAt" to FieldValue.serverTimestamp()))
            }
        }
        onDispose { reactions.remove(); reads?.remove() }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
    Card(
        modifier = Modifier.fillMaxWidth(0.92f).padding(vertical = 4.dp).animateContentSize(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = if (isMine) 6.dp else 20.dp, bottomStart = if (isMine) 20.dp else 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isMine) 8.dp else 5.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProfilePhoto(msg.photoData, msg.avatar, 42)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(msg.name, style = MaterialTheme.typography.titleSmall,
                        color = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary)
                    Text(if (isMine) "رسالتك" else "عضو في المجتمع", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (msg.edited) AssistChip(onClick = {}, label = { Text("معدّلة") }, enabled = false)
            }

            if (msg.replyText.isNotBlank()) {
                Spacer(Modifier.height(9.dp))
                Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(9.dp)) {
                        Text("رد على ${msg.replyName}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(msg.replyText, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                }
            }

            Spacer(Modifier.height(9.dp))
            Text(msg.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
            if (msg.createdAt != null) {
                Spacer(Modifier.height(7.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text(formatMessageTime(msg.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (isMine && publicChat) {
                        Spacer(Modifier.width(5.dp))
                        Icon(Icons.Default.DoneAll, contentDescription = "حالة القراءة", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            if (publicChat) {
                HorizontalDivider(Modifier.padding(vertical = 7.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("👍", "❤️", "😂", "👏", "🙏").forEach { emoji ->
                        val count = reactionCounts[emoji] ?: 0
                        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)) {
                            TextButton(onClick = {
                                val ref = db.collection("messages").document(msg.id).collection("reactions").document(currentUid)
                                ref.get().addOnSuccessListener { existing ->
                                    if (existing.getString("emoji") == emoji) ref.delete()
                                    else ref.set(mapOf("uid" to currentUid, "emoji" to emoji, "updatedAt" to FieldValue.serverTimestamp()))
                                }
                            }, contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp)) {
                                Text("$emoji  $count", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                if ((isMine || admin) && readCount > 0) {
                    Spacer(Modifier.height(3.dp))
                    Text("قُرئت بواسطة $readCount", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }

            if (canManage) {
                HorizontalDivider(Modifier.padding(top = 7.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onReply) { Icon(Icons.Default.Reply, null, Modifier.size(17.dp)); Spacer(Modifier.width(3.dp)); Text("رد") }
                    TextButton(onClick = onEdit) { Icon(Icons.Default.Edit, null, Modifier.size(17.dp)); Spacer(Modifier.width(3.dp)); Text("تعديل") }
                    TextButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, null, Modifier.size(17.dp)); Spacer(Modifier.width(3.dp)); Text("حذف") }
                    if (admin && publicChat) TextButton(onClick = onPin) { Icon(Icons.Default.PushPin, null, Modifier.size(17.dp)); Spacer(Modifier.width(3.dp)); Text("تثبيت") }
                }
            }
        }
    }
    }
}

private fun openPrivate(db: FirebaseFirestore, memberId: String, memberName: String, onOpened: (String) -> Unit, onError: (String) -> Unit) {
    val ref = db.collection("privateChats").document(memberId)
    ref.get().addOnSuccessListener { snap ->
        if (snap.exists()) onOpened(memberId)
        else ref.set(mapOf("memberId" to memberId, "memberName" to memberName, "adminUid" to ADMIN_UID, "createdAt" to FieldValue.serverTimestamp()))
            .addOnSuccessListener { onOpened(memberId) }
            .addOnFailureListener { onError("تعذر فتح المحادثة الخاصة: ${it.localizedMessage}") }
    }.addOnFailureListener { onError("تعذر فتح المحادثة الخاصة: ${it.localizedMessage}") }
}

@Composable
private fun ProfilePhoto(photoData: String, fallback: String, size: Int) {
    val bitmap = remember(photoData) {
        try {
            if (photoData.isBlank()) null else {
                val bytes = Base64.decode(photoData, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
        } catch (_: Exception) { null }
    }
    if (bitmap != null) Image(bitmap, "الصورة الشخصية", Modifier.size(size.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    else Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) { Text(fallback, style = MaterialTheme.typography.headlineMedium) }
}

private fun compressProfilePhoto(context: android.content.Context, uri: Uri): String? {
    return try {
        val source = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val scale = minOf(1f, 512f / maxOf(source.width, source.height))
        val resized = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true) else source
        var quality = 70
        var bytes: ByteArray
        do {
            val output = ByteArrayOutputStream()
            resized.compress(Bitmap.CompressFormat.JPEG, quality, output)
            bytes = output.toByteArray()
            quality -= 10
        } while (bytes.size > 180_000 && quality >= 30)
        if (resized !== source) resized.recycle()
        source.recycle()
        if (bytes.size > 180_000) null else Base64.encodeToString(bytes, Base64.NO_WRAP)
    } catch (_: Exception) { null }
}
