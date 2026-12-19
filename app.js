import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import { getAuth, onAuthStateChanged, createUserWithEmailAndPassword, signInWithEmailAndPassword, signOut, signInAnonymously } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import { getFirestore, collection, addDoc, query, orderBy, limit, onSnapshot, doc, getDoc, setDoc, serverTimestamp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";
import { firebaseConfig, ADMIN_UID } from "./firebase-config.js";

const $ = (id) => document.getElementById(id);
const app = initializeApp(firebaseConfig);
const auth = getAuth(app);
const db = getFirestore(app);
let registerMode = false, adminMode = false, currentUser = null, unsubscribeMessages = null, chatOpen = true;

const normalizePhone = (value) => value.replace(/\D/g, "");
const memberEmail = (phone) => `member.${normalizePhone(phone)}@members.maarefa-chat.com`;

function showStatus(id, message) { $(id).textContent = message || ""; }
function setMode(register, admin = false) {
  registerMode = register;
  adminMode = admin;
  $("registerTab").classList.toggle("active", register);
  $("loginTab").classList.toggle("active", !register && !admin);
  $("adminTab").classList.toggle("active", admin);
  $("nameLabel").classList.toggle("hidden", !register);
  $("phoneLabel").classList.toggle("hidden", admin);
  $("emailLabel").classList.toggle("hidden", !admin);
  $("phone").required = !admin;
  $("adminEmail").required = admin;
  $("authSubmit").textContent = register ? "إنشاء الحساب" : (admin ? "دخول المدير" : "دخول");
  $("authHint").textContent = register ? "أدخل اسمك ورقم جوالك وأنشئ رقمًا سريًا." : (admin ? "أدخل البريد الإلكتروني وكلمة مرور حساب المدير." : "أدخل رقم الجوال والرقم السري للمتابعة.");
  showStatus("authStatus", "");
}
$("loginTab").addEventListener("click", () => setMode(false, false));
$("registerTab").addEventListener("click", () => setMode(true, false));
$("adminTab").addEventListener("click", () => setMode(false, true));

$("authForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  const phone = normalizePhone($("phone").value);
  const pin = $("pin").value;
  const name = $("fullName").value.trim();
  const adminEmail = $("adminEmail").value.trim();
  if (adminMode && !adminEmail) return showStatus("authStatus", "أدخل البريد الإلكتروني للمدير.");
  if (!adminMode && phone.length < 7) return showStatus("authStatus", "يرجى إدخال رقم جوال صحيح.");
  if (pin.length < 6) return showStatus("authStatus", "كلمة المرور يجب أن تتكون من 6 خانات على الأقل.");
  if (registerMode && !name) return showStatus("authStatus", "يرجى كتابة الاسم الكامل.");
  try {
    $("authSubmit").disabled = true;
    if (adminMode) {
      await signInWithEmailAndPassword(auth, adminEmail, pin);
    } else if (registerMode) {
      const credential = await createUserWithEmailAndPassword(auth, memberEmail(phone), pin);
      await setDoc(doc(db, "members", credential.user.uid), {
        name, phone, createdAt: serverTimestamp(), role: "member"
      });
    } else {
      await signInWithEmailAndPassword(auth, memberEmail(phone), pin);
    }
  } catch (error) {
    const messages = {
      "auth/email-already-in-use": "هذا الرقم مسجل مسبقًا. اختر تسجيل الدخول.",
      "auth/invalid-credential": "بيانات الدخول غير صحيحة.",
      "auth/user-not-found": "الحساب غير موجود.",
      "auth/wrong-password": "كلمة المرور غير صحيحة.",
      "auth/weak-password": "اختر رقمًا سريًا أقوى، 6 خانات على الأقل.",
      "auth/operation-not-allowed": "فعّل Email/Password من Firebase Authentication."
    };
    showStatus("authStatus", messages[error.code] || `تعذر إكمال العملية: ${error.message}`);
  } finally { $("authSubmit").disabled = false; }
});

onAuthStateChanged(auth, async (user) => {
  currentUser = user;
  const signedIn = !!user && !user.isAnonymous;
  $("authPanel").classList.toggle("hidden", signedIn);
  $("chatPanel").classList.toggle("hidden", !signedIn);
  if (!signedIn) {
    if (unsubscribeMessages) unsubscribeMessages();
    return;
  }
  const admin = user.uid === ADMIN_UID;
  $("whoami").textContent = admin ? "المدير الرئيسي" : "عضو";
  $("adminControls").classList.toggle("hidden", !admin);
  if (admin) await ensureChatSettings();
  await refreshChatState();
  listenMessages();
});

async function ensureChatSettings() {
  const ref = doc(db, "settings", "chat");
  const snap = await getDoc(ref);
  if (!snap.exists()) await setDoc(ref, { isOpen: true });
}
async function refreshChatState() {
  const snap = await getDoc(doc(db, "settings", "chat"));
  chatOpen = snap.exists() ? snap.data().isOpen === true : false;
  $("chatState").textContent = `حالة الدردشة: ${chatOpen ? "مفتوحة" : "مغلقة"}`;
  $("toggleChatBtn").textContent = chatOpen ? "إغلاق الدردشة للجميع" : "فتح الدردشة للجميع";
  $("messageInput").disabled = !chatOpen;
  $("messageForm").querySelector("button").disabled = !chatOpen;
}
$("toggleChatBtn").addEventListener("click", async () => {
  if (currentUser?.uid !== ADMIN_UID) return;
  try {
    await setDoc(doc(db, "settings", "chat"), { isOpen: !chatOpen }, { merge: true });
    await refreshChatState();
  } catch (error) { showStatus("chatStatus", error.message); }
});

function listenMessages() {
  if (unsubscribeMessages) unsubscribeMessages();
  const q = query(collection(db, "messages"), orderBy("createdAt", "asc"), limit(100));
  unsubscribeMessages = onSnapshot(q, (snapshot) => {
    const area = $("messages");
    area.innerHTML = "";
    if (snapshot.empty) { area.innerHTML = '<p class="empty">لا توجد رسائل بعد. كن أول من يشارك.</p>'; return; }
    snapshot.forEach((item) => {
      const data = item.data();
      const bubble = document.createElement("div");
      bubble.className = "bubble";
      const body = document.createElement("span");
      body.textContent = data.text || "";
      const meta = document.createElement("small");
      meta.className = "meta";
      meta.textContent = data.name || "عضو";
      bubble.append(body, meta);
      area.appendChild(bubble);
    });
    area.scrollTop = area.scrollHeight;
  }, (error) => showStatus("chatStatus", error.message));
}
$("messageForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  const text = $("messageInput").value.trim();
  if (!text || !currentUser || !chatOpen) return;
  try {
    const memberSnap = await getDoc(doc(db, "members", currentUser.uid));
    const name = currentUser.uid === ADMIN_UID ? "المدير" : (memberSnap.data()?.name || "عضو");
    await addDoc(collection(db, "messages"), { text, name, uid: currentUser.uid, createdAt: serverTimestamp() });
    $("messageInput").value = "";
    showStatus("chatStatus", "");
  } catch (error) { showStatus("chatStatus", error.message); }
});
$("logoutBtn").addEventListener("click", () => signOut(auth));
