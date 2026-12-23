package com.maarefa.ratbynews

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.FieldValue

private const val ADMIN_UID = "DSWeq5pJSJRfmVd8c8waFKjuIif2"
private const val MEMBER_DOMAIN = "@members.maarefa-chat.com"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirebaseApp.initializeApp(this)
        setContent { MaarefaApp() }
    }
}

private data class ChatMessage(val id: String, val name: String, val text: String, val avatar: String)

@Composable
private fun MaarefaApp() {
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseFirestore.getInstance() }
    var user by remember { mutableStateOf(auth.currentUser) }
    var adminMode by remember { mutableStateOf(false) }
    var registerMode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(emptyList<ChatMessage>()) }
    var chatOpen by remember { mutableStateOf(true) }
    var suspended by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val isAdmin = user?.uid == ADMIN_UID

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { user = it.currentUser }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    DisposableEffect(user?.uid) {
        val uid = user?.uid
        if (uid == null) return@DisposableEffect onDispose { }
        val settingsListener = db.document("settings/chat").addSnapshotListener { snap, error ->
            if (error != null) status = "تعذر تحديث حالة الدردشة: ${error.localizedMessage}"
            else chatOpen = snap?.getBoolean("isOpen") == true
        }
        val profileListener = if (uid != ADMIN_UID) db.document("members/$uid").addSnapshotListener { snap, error ->
            if (error != null) status = "تعذر قراءة ملف العضو."
            else suspended = snap?.getBoolean("isSuspended") != false
        } else null
        val messageListener = db.collection("messages").orderBy("createdAt", Query.Direction.DESCENDING).limit(100)
            .addSnapshotListener { snap, error ->
                if (error != null) status = "تعذر تحميل الرسائل: ${error.localizedMessage}"
                else messages = snap?.documents?.reversed()?.map {
                    ChatMessage(it.id, it.getString("name") ?: "عضو", it.getString("text") ?: "", it.getString("avatar") ?: "🙂")
                } ?: emptyList()
            }
        onDispose { settingsListener.remove(); profileListener?.remove(); messageListener.remove() }
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF167A4A), secondary = androidx.compose.ui.graphics.Color(0xFFC49A35))) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (user == null) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("معرفة راتبي + الأخبار", style = MaterialTheme.typography.headlineSmall)
                    Text("منصة التواصل الرسمية", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !adminMode && !registerMode, onClick = { adminMode = false; registerMode = false }, label = { Text("دخول عضو") })
                        FilterChip(selected = registerMode, onClick = { adminMode = false; registerMode = true }, label = { Text("حساب جديد") })
                        FilterChip(selected = adminMode, onClick = { adminMode = true; registerMode = false }, label = { Text("المدير") })
                    }
                    if (registerMode) OutlinedTextField(name, { name = it }, label = { Text("الاسم الكامل") }, modifier = Modifier.fillMaxWidth())
                    if (adminMode) OutlinedTextField(email, { email = it }, label = { Text("البريد الإلكتروني") }, modifier = Modifier.fillMaxWidth())
                    else OutlinedTextField(phone, { phone = it }, label = { Text("رقم الهاتف") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it }, label = { Text("الرقم السري") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        status = ""
                        val cleanPhone = phone.filter(Char::isDigit)
                        if (password.length < 6 || (!adminMode && cleanPhone.length < 7) || (registerMode && name.isBlank())) {
                            status = "تحقق من البيانات؛ الرقم السري 6 خانات على الأقل."
                        } else {
                            val task = if (adminMode) auth.signInWithEmailAndPassword(email.trim(), password)
                            else if (registerMode) auth.createUserWithEmailAndPassword("member.$cleanPhone$MEMBER_DOMAIN", password)
                            else auth.signInWithEmailAndPassword("member.$cleanPhone$MEMBER_DOMAIN", password)
                            task.addOnSuccessListener { result ->
                                if (registerMode && result.user != null) {
                                    val uid = result.user!!.uid
                                    db.document("members/$uid").set(mapOf("name" to name.trim(), "phone" to cleanPhone, "avatar" to "🙂", "createdAt" to FieldValue.serverTimestamp(), "role" to "member", "isSuspended" to false))
                                        .addOnFailureListener { status = "تم إنشاء الحساب لكن تعذر حفظ الملف: ${it.localizedMessage}" }
                                }
                            }.addOnFailureListener { status = "تعذر تسجيل الدخول: ${it.localizedMessage}" }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (registerMode) "إنشاء الحساب" else "دخول") }
                    if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                }
            } else {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column { Text("معرفة راتبي + الأخبار", style = MaterialTheme.typography.titleLarge); Text(if (isAdmin) "المدير الرئيسي" else "الدردشة العامة") }
                        TextButton(onClick = { auth.signOut() }) { Text("خروج") }
                    }
                    Text(if (chatOpen) "الدردشة مفتوحة" else "الدردشة مغلقة")
                    if (!isAdmin && suspended) Text("حسابك معلّق من الإدارة.", color = MaterialTheme.colorScheme.error)
                    if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = false) {
                        items(messages, key = { it.id }) { msg ->
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(14.dp)) {
                                Column(Modifier.padding(12.dp)) {
                                    Text("${msg.avatar}  ${msg.name}", style = MaterialTheme.typography.labelMedium)
                                    Text(msg.text)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("اكتب رسالتك") }, enabled = chatOpen && !suspended)
                        IconButton(enabled = draft.isNotBlank() && chatOpen && !suspended, onClick = {
                            val text = draft.trim()
                            val uid = user?.uid ?: return@IconButton
                            db.document("members/$uid").get().addOnSuccessListener { profile ->
                                val senderName = if (isAdmin) "المدير" else profile.getString("name") ?: "عضو"
                                val avatar = if (isAdmin) "👑" else profile.getString("avatar") ?: "🙂"
                                db.collection("messages").add(mapOf("text" to text, "name" to senderName, "avatar" to avatar, "uid" to uid, "createdAt" to FieldValue.serverTimestamp()))
                                    .addOnSuccessListener { draft = "" }
                                    .addOnFailureListener { status = "تعذر إرسال الرسالة: ${it.localizedMessage}" }
                            }
                        }) { Icon(Icons.Default.Send, contentDescription = "إرسال") }
                    }
                    if (isAdmin) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = {
                            db.document("settings/chat").update("isOpen", !chatOpen)
                                .addOnFailureListener { status = "تعذر تغيير حالة الدردشة: ${it.localizedMessage}" }
                        }, modifier = Modifier.fillMaxWidth()) { Text(if (chatOpen) "إغلاق الدردشة للجميع" else "فتح الدردشة للجميع") }
                    }
                }
            }
        }
    }
}
