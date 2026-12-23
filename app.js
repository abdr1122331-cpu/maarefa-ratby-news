import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import { getAuth, onAuthStateChanged, createUserWithEmailAndPassword, signInWithEmailAndPassword, signOut, signInAnonymously } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import { getFirestore, collection, addDoc, query, orderBy, limit, onSnapshot, doc, getDoc, setDoc, updateDoc, deleteDoc, serverTimestamp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";
import { firebaseConfig, ADMIN_UID } from "./firebase-config.js";

const $ = (id) => document.getElementById(id);
const app = initializeApp(firebaseConfig);
const auth = getAuth(app);
const db = getFirestore(app);
let registerMode = false, adminMode = false, currentUser = null, currentProfile = null, unsubscribeMessages = null, unsubscribeMembers = null, unsubscribeChatSettings = null, unsubscribePrivateInbox = null, unsubscribePrivateMessages = null, presenceTimer = null, presenceDisplayTimer = null, chatOpen = true, cachedMembers = [], selectedReply = null, pinnedMessage = null, selectedPrivateMemberId = null;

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
        name, phone, avatar: "🙂", createdAt: serverTimestamp(), role: "member", isSuspended: false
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
  stopPresence();
  const signedIn = !!user && !user.isAnonymous;
  $("authPanel").classList.toggle("hidden", signedIn);
  $("chatPanel").classList.toggle("hidden", !signedIn);
  if (!signedIn) {
    if (unsubscribeMessages) unsubscribeMessages();
    if (unsubscribePrivateInbox) { unsubscribePrivateInbox(); unsubscribePrivateInbox = null; }
    if (unsubscribePrivateMessages) { unsubscribePrivateMessages(); unsubscribePrivateMessages = null; }
    currentProfile = null;
    return;
  }
  const admin = user.uid === ADMIN_UID;
  $("whoami").textContent = admin ? "المدير الرئيسي" : "عضو";
  $("chatContent").classList.remove("hidden");
  $("profilePanel").classList.add("hidden");
  $("chatNav").classList.add("active");
  $("profileNav").classList.remove("active");
  currentProfile = null;
  $("adminControls").classList.toggle("hidden", !admin);
  if (admin) {
    // Keep the main dashboard compact; open the full member list only on request.
    $("membersToolbar").classList.remove("hidden");
    $("membersAdmin").classList.add("hidden");
    $("membersToggle").setAttribute("aria-expanded", "false");
    $("membersToggleIcon").textContent = "＋";
    listenMembers();
    presenceDisplayTimer = setInterval(() => renderMembers(), 30000);
    try {
      await ensureChatSettings();
    } catch (error) {
      showStatus("membersStatus", `تعذر قراءة إعدادات الدردشة: ${error.message}`);
    }
  } else {
    startPresence(user.uid);
    $("membersToolbar").classList.add("hidden");
    $("membersAdmin").classList.add("hidden");
    if (unsubscribeMembers) { unsubscribeMembers(); unsubscribeMembers = null; }
    const memberSnap = await getDoc(doc(db, "members", user.uid));
    currentProfile = memberSnap.exists() ? memberSnap.data() : null;
    renderProfile();
    if (memberSnap.exists() && memberSnap.data().isSuspended === true) {
      $("messageInput").disabled = true;
      $("messageForm").querySelector("button").disabled = true;
      showStatus("chatStatus", "تم تعليق المراسلة لهذا الحساب من الإدارة.");
    }
  }
  if (admin) renderProfile();
  await refreshChatState();
  listenChatSettings();
  listenMessages();
  listenPrivateInbox();
});


function renderProfile() {
  const isAdmin = currentUser?.uid === ADMIN_UID;
  if (isAdmin) {
    $("profileName").value = "المدير الرئيسي";
    $("profileName").readOnly = true;
    $("profileAvatar").disabled = true;
    $("profileAvatarPreview").textContent = "👑";
    $("profilePhone").value = "حساب الإدارة";
    $("profileStatus").textContent = "ملف المدير الرئيسي محمي من التعديل من هذه الصفحة.";
    $("profileForm").querySelector(".profile-save").classList.add("hidden");
    return;
  }
  $("profileName").readOnly = false;
  $("profileAvatar").disabled = false;
  $("profileForm").querySelector(".profile-save").classList.remove("hidden");
  $("profileName").value = currentProfile?.name || "";
  $("profileAvatar").value = currentProfile?.avatar || "🙂";
  $("profileAvatarPreview").textContent = currentProfile?.avatar || "🙂";
  $("profilePhone").value = currentProfile?.phone || "";
  showStatus("profileStatus", "");
}
$("profileAvatar").addEventListener("change", () => {
  $("profileAvatarPreview").textContent = $("profileAvatar").value;
});
$("chatNav").addEventListener("click", () => {
  $("chatContent").classList.remove("hidden");
  $("profilePanel").classList.add("hidden");
  $("chatNav").classList.add("active");
  $("profileNav").classList.remove("active");
  $("privateNav").classList.remove("active");
  $("privatePanel").classList.add("hidden");
});
$("profileNav").addEventListener("click", () => {
  $("chatContent").classList.add("hidden");
  $("profilePanel").classList.remove("hidden");
  $("profileNav").classList.add("active");
  $("chatNav").classList.remove("active");
  $("privateNav").classList.remove("active");
  $("privatePanel").classList.add("hidden");
  renderProfile();
});
$("privateNav").addEventListener("click", () => openPrivateSection());
$("profileForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!currentUser || currentUser.uid === ADMIN_UID) return;
  const name = $("profileName").value.trim();
  const avatar = $("profileAvatar").value;
  const allowedAvatars = ["🙂","😀","😎","🌟","👑","🦋","🌹","⚡","🎓","💬"];
  if (name.length < 2 || name.length > 50) return showStatus("profileStatus", "اكتب اسمًا من حرفين إلى 50 حرفًا.");
  if (!allowedAvatars.includes(avatar)) return showStatus("profileStatus", "اختر صورة رمزية من القائمة.");
  try {
    $("profileForm").querySelector(".profile-save").disabled = true;
    await updateDoc(doc(db, "members", currentUser.uid), { name, avatar });
    currentProfile = { ...(currentProfile || {}), name, avatar };
    $("whoami").textContent = name;
    showStatus("profileStatus", "تم حفظ ملفك الشخصي بنجاح.");
  } catch (error) {
    showStatus("profileStatus", "تعذر حفظ التعديلات: " + error.message);
  } finally {
    $("profileForm").querySelector(".profile-save").disabled = false;
  }
});
function applyTheme(theme) {
  const dark = theme === "dark";
  document.body.classList.toggle("theme-dark", dark);
  $("themeToggle").textContent = dark ? "☀️ الوضع النهاري" : "🌙 الوضع الليلي";
  $("themeToggle").setAttribute("aria-pressed", String(dark));
  try { localStorage.setItem("maarefa-theme", dark ? "dark" : "light"); } catch (_) {}
}
let savedTheme = "light";
try { savedTheme = localStorage.getItem("maarefa-theme") || "light"; } catch (_) {}
applyTheme(savedTheme);
$("themeToggle").addEventListener("click", () => {
  applyTheme(document.body.classList.contains("theme-dark") ? "light" : "dark");
});

async function ensureChatSettings() {
  const ref = doc(db, "settings", "chat");
  const snap = await getDoc(ref);
  if (!snap.exists()) await setDoc(ref, { isOpen: true });
}
function renderPinnedMessage() {
  const area = $("pinnedMessage");
  if (!area) return;
  area.classList.toggle("hidden", !pinnedMessage);
  if (!pinnedMessage) return;
  $("pinnedMessageText").textContent = pinnedMessage.text || "";
  $("pinnedMessageAuthor").textContent = pinnedMessage.name || "إعلان مثبت";
  $("unpinMessageBtn").classList.toggle("hidden", currentUser?.uid !== ADMIN_UID);
}
function listenChatSettings() {
  if (unsubscribeChatSettings) unsubscribeChatSettings();
  unsubscribeChatSettings = onSnapshot(doc(db, "settings", "chat"), (snap) => {
    const settings = snap.exists() ? snap.data() : {};
    chatOpen = settings.isOpen === true;
    pinnedMessage = settings.pinnedMessage || null;
    $("chatState").textContent = `حالة الدردشة: ${chatOpen ? "مفتوحة" : "مغلقة"}`;
    $("toggleChatBtn").textContent = chatOpen ? "إغلاق الدردشة للجميع" : "فتح الدردشة للجميع";
    renderPinnedMessage();
    refreshMessageInputState();
  }, (error) => {
    console.warn("تعذر الاستماع المباشر لإعدادات الدردشة:", error);
    // Keep transient listener errors from showing a misleading red warning to members.
    if (currentUser?.uid === ADMIN_UID) {
      showStatus("chatStatus", "تعذر تحديث إعدادات الدردشة مباشرة. حدّث الصفحة إذا لم تتحدث الحالة.");
    }
  });
}
async function pinMessage(id, data) {
  if (currentUser?.uid !== ADMIN_UID) return;
  try {
    await setDoc(doc(db, "settings", "chat"), {
      pinnedMessage: { id, text: data.text || "", name: data.name || "عضو", pinnedAt: serverTimestamp() }
    }, { merge: true });
    showStatus("chatStatus", "تم تثبيت الرسالة للجميع.");
  } catch (error) { showStatus("chatStatus", "تعذر تثبيت الرسالة: " + error.message); }
}
async function unpinMessage() {
  if (currentUser?.uid !== ADMIN_UID) return;
  try {
    await updateDoc(doc(db, "settings", "chat"), { pinnedMessage: null });
    showStatus("chatStatus", "تم إلغاء تثبيت الرسالة.");
  } catch (error) { showStatus("chatStatus", "تعذر إلغاء التثبيت: " + error.message); }
}
$("unpinMessageBtn").addEventListener("click", unpinMessage);

function refreshMessageInputState() {
  const input = $("messageInput");
  if (!input || !currentUser) return;
  const apply = async () => {
    let suspended = false;
    if (currentUser.uid !== ADMIN_UID) {
      const memberSnap = await getDoc(doc(db, "members", currentUser.uid));
      suspended = !memberSnap.exists() || memberSnap.data().isSuspended === true;
    }
    input.disabled = !chatOpen || suspended;
    $("messageForm").querySelector("button").disabled = !chatOpen || suspended;
    if (suspended && currentUser.uid !== ADMIN_UID) showStatus("chatStatus", "تم تعليق المراسلة لهذا الحساب من الإدارة.");
  };
  apply();
}
async function refreshChatState() {
  const snap = await getDoc(doc(db, "settings", "chat"));
  chatOpen = snap.exists() ? snap.data().isOpen === true : false;
  $("chatState").textContent = `حالة الدردشة: ${chatOpen ? "مفتوحة" : "مغلقة"}`;
  $("toggleChatBtn").textContent = chatOpen ? "إغلاق الدردشة للجميع" : "فتح الدردشة للجميع";
  pinnedMessage = snap.exists() ? (snap.data().pinnedMessage || null) : null;
  renderPinnedMessage();
  let suspended = false;
  if (currentUser && currentUser.uid !== ADMIN_UID) {
    const memberSnap = await getDoc(doc(db, "members", currentUser.uid));
    suspended = !memberSnap.exists() || memberSnap.data().isSuspended === true;
  }
  $("messageInput").disabled = !chatOpen || suspended;
  $("messageForm").querySelector("button").disabled = !chatOpen || suspended;
  if (suspended && currentUser?.uid !== ADMIN_UID) showStatus("chatStatus", "تم تعليق المراسلة لهذا الحساب من الإدارة.");
}
$("toggleChatBtn").addEventListener("click", async () => {
  if (currentUser?.uid !== ADMIN_UID) return;
  try {
    await setDoc(doc(db, "settings", "chat"), { isOpen: !chatOpen }, { merge: true });
    await refreshChatState();
  } catch (error) { showStatus("chatStatus", error.message); }
});


function showPrivatePanel() {
  $("chatContent").classList.add("hidden");
  $("profilePanel").classList.add("hidden");
  $("privatePanel").classList.remove("hidden");
  $("chatNav").classList.remove("active");
  $("profileNav").classList.remove("active");
  $("privateNav").classList.add("active");
}
function listenPrivateInbox() {
  if (unsubscribePrivateInbox) unsubscribePrivateInbox();
  if (currentUser?.uid === ADMIN_UID) {
    const inboxQuery = query(collection(db, "privateChats"), orderBy("updatedAt", "desc"));
    unsubscribePrivateInbox = onSnapshot(inboxQuery, (snapshot) => {
      const area = $("privateInbox");
      area.innerHTML = "";
      if (snapshot.empty) {
        area.textContent = "لا توجد مراسلات خاصة حتى الآن.";
        return;
      }
      snapshot.forEach((item) => {
        const data = item.data();
        const button = document.createElement("button");
        button.type = "button";
        button.className = "private-inbox-item";
        button.textContent = (data.memberName || "عضو") + " — " + (data.lastMessage || "ابدأ المحادثة");
        button.addEventListener("click", () => openPrivateChat(item.id, data.memberName || "عضو"));
        area.appendChild(button);
      });
    }, (error) => showStatus("privateStatus", "تعذر تحميل المراسلات: " + error.message));
  } else {
    $("privateInbox").textContent = "محادثتك الخاصة مع مدير القناة.";
  }
}
function openPrivateSection() {
  if (!currentUser) return;
  showPrivatePanel();
  if (currentUser.uid === ADMIN_UID) {
    $("privateTitle").textContent = "المراسلات الخاصة مع الأعضاء";
    $("privateHint").textContent = "اختر محادثة من القائمة أو افتح مراسلة من إدارة الأعضاء.";
    $("privateThread").classList.add("hidden");
  } else {
    openPrivateChat(currentUser.uid, "مدير القناة");
  }
}
async function openPrivateChat(memberId, memberName) {
  if (!currentUser) return;
  if (currentUser.uid !== ADMIN_UID && memberId !== currentUser.uid) return;
  selectedPrivateMemberId = memberId;
  showPrivatePanel();
  $("privateTitle").textContent = currentUser.uid === ADMIN_UID ? "محادثة خاصة مع " + memberName : "مراسلة مدير القناة";
  $("privateHint").textContent = "هذه المحادثة خاصة بينك وبين مدير القناة فقط.";
  $("privateThread").classList.remove("hidden");
  $("privateMessages").innerHTML = '<p class="empty">جارٍ تحميل المحادثة...</p>';
  if (unsubscribePrivateMessages) unsubscribePrivateMessages();
  const chatRef = doc(db, "privateChats", memberId);
  try {
    const memberSnap = await getDoc(doc(db, "members", memberId));
    const resolvedName = memberSnap.exists() ? (memberSnap.data().name || memberName) : memberName;
    if (! (await getDoc(chatRef)).exists()) {
      await setDoc(chatRef, {
        memberId,
        memberName: resolvedName,
        adminUid: ADMIN_UID,
        createdAt: serverTimestamp()
      });
    }
    const messagesQuery = query(collection(db, "privateChats", memberId, "messages"), orderBy("createdAt", "asc"), limit(200));
    unsubscribePrivateMessages = onSnapshot(messagesQuery, (snapshot) => {
      const area = $("privateMessages");
      area.innerHTML = "";
      if (snapshot.empty) {
        area.innerHTML = '<p class="empty">ابدأ المحادثة بإرسال أول رسالة.</p>';
        return;
      }
      snapshot.forEach((item) => {
        const data = item.data();
        const bubble = document.createElement("div");
        bubble.className = "private-bubble" + (data.uid === currentUser.uid ? " mine" : "");
        const body = document.createElement("div");
        body.textContent = data.text || "";
        const meta = document.createElement("small");
        const time = data.createdAt?.toDate ? new Intl.DateTimeFormat("ar", { hour: "2-digit", minute: "2-digit" }).format(data.createdAt.toDate()) : "";
        meta.textContent = (data.uid === ADMIN_UID ? "مدير القناة" : (data.name || "عضو")) + (time ? " · " + time : "");
        bubble.append(body, meta);
        area.appendChild(bubble);
      });
      area.scrollTop = area.scrollHeight;
    }, (error) => showStatus("privateStatus", "تعذر تحميل الرسائل الخاصة: " + error.message));
  } catch (error) {
    showStatus("privateStatus", "تعذر فتح المحادثة الخاصة: " + error.message);
  }
}
$("privateMessageForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  const text = $("privateMessageInput").value.trim();
  if (!text || !currentUser || !selectedPrivateMemberId) return;
  if (currentUser.uid !== ADMIN_UID && selectedPrivateMemberId !== currentUser.uid) return;
  try {
    if (currentUser.uid !== ADMIN_UID) {
      const memberSnap = await getDoc(doc(db, "members", currentUser.uid));
      if (!memberSnap.exists() || memberSnap.data().isSuspended === true) {
        showStatus("privateStatus", "لا يمكن إرسال الرسالة؛ حسابك معلّق من الإدارة.");
        return;
      }
    }
    const memberSnap = await getDoc(doc(db, "members", selectedPrivateMemberId));
    const memberName = memberSnap.exists() ? (memberSnap.data().name || "عضو") : "عضو";
    const chatRef = doc(db, "privateChats", selectedPrivateMemberId);
    await setDoc(chatRef, {
      memberId: selectedPrivateMemberId, memberName, adminUid: ADMIN_UID,
      lastMessage: text.slice(0, 160), lastSenderUid: currentUser.uid, updatedAt: serverTimestamp()
    }, { merge: true });
    await addDoc(collection(db, "privateChats", selectedPrivateMemberId, "messages"), {
      uid: currentUser.uid,
      name: currentUser.uid === ADMIN_UID ? "مدير القناة" : (currentProfile?.name || memberName),
      text, createdAt: serverTimestamp()
    });
    $("privateMessageInput").value = "";
    showStatus("privateStatus", "");
  } catch (error) {
    showStatus("privateStatus", "تعذر إرسال الرسالة: " + error.message);
  }
});

function startPresence(memberId) {
  const updatePresence = async () => {
    if (!currentUser || currentUser.uid !== memberId || currentUser.uid === ADMIN_UID) return;
    try { await updateDoc(doc(db, "members", memberId), { lastSeen: serverTimestamp() }); }
    catch (error) { console.warn("تعذر تحديث آخر ظهور:", error); }
  };
  updatePresence();
  presenceTimer = setInterval(updatePresence, 45000);
}

function stopPresence() {
  if (presenceTimer) { clearInterval(presenceTimer); presenceTimer = null; }
  if (presenceDisplayTimer) { clearInterval(presenceDisplayTimer); presenceDisplayTimer = null; }
}

$("membersToggle").addEventListener("click", () => {
  if (currentUser?.uid !== ADMIN_UID) return;
  const opening = $("membersAdmin").classList.contains("hidden");
  $("membersAdmin").classList.toggle("hidden", !opening);
  $("membersToggle").setAttribute("aria-expanded", String(opening));
  $("membersToggleIcon").textContent = opening ? "－" : "＋";
});

function listenMembers() {
  if (unsubscribeMembers) unsubscribeMembers();
  unsubscribeMembers = onSnapshot(collection(db, "members"), (snapshot) => {
    cachedMembers = snapshot.docs.map((item) => ({ id: item.id, ...item.data() }));
    renderMembers();
  }, (error) => showStatus("membersStatus", `تعذر تحميل المشتركين: ${error.message}`));
}

function renderMembers() {
  const area = $("membersList");
  const term = $("memberSearch").value.trim().toLowerCase();
  const activeCount = cachedMembers.filter((member) => member.isSuspended !== true).length;
  const suspendedCount = cachedMembers.length - activeCount;
  const now = Date.now();
  const onlineCount = cachedMembers.filter((member) => {
    const lastSeen = member.lastSeen?.toDate ? member.lastSeen.toDate().getTime() : 0;
    return member.isSuspended !== true && lastSeen > 0 && (now - lastSeen) <= 120000;
  }).length;
  $("membersTotal").textContent = cachedMembers.length;
  $("membersOnline").textContent = onlineCount;
  $("membersActive").textContent = activeCount;
  $("membersSuspended").textContent = suspendedCount;
  const filtered = cachedMembers.filter((member) =>
    String(member.name || "").toLowerCase().includes(term) || String(member.phone || "").toLowerCase().includes(term)
  ).sort((a, b) => {
    const aDate = a.createdAt?.toDate ? a.createdAt.toDate().getTime() : 0;
    const bDate = b.createdAt?.toDate ? b.createdAt.toDate().getTime() : 0;
    return bDate - aDate;
  });
  area.innerHTML = "";
  if (!filtered.length) {
    const empty = document.createElement("p");
    empty.className = "empty-members";
    empty.textContent = cachedMembers.length ? "لا توجد نتائج مطابقة." : "لا يوجد مشتركون مسجلون حتى الآن.";
    area.appendChild(empty);
    return;
  }
  filtered.forEach((member, index) => {
    const card = document.createElement("article");
    card.className = "member-card";
    const identity = document.createElement("div");
    identity.className = "member-identity";
    const avatar = document.createElement("div");
    avatar.className = "member-avatar";
    avatar.textContent = (member.name || "ع").trim().charAt(0).toUpperCase();
    const details = document.createElement("div");
    details.className = "member-details";
    const heading = document.createElement("div");
    heading.className = "member-heading";
    const name = document.createElement("strong");
    name.textContent = member.name || "بدون اسم";
    const number = document.createElement("span");
    number.className = "member-number";
    number.textContent = String(index + 1).padStart(2, "0");
    heading.append(name, number);
    const phone = document.createElement("span");
    phone.textContent = member.phone || "لا يوجد رقم";
    const joined = document.createElement("span");
    joined.className = "member-joined";
    const date = member.createdAt?.toDate ? member.createdAt.toDate() : null;
    joined.textContent = date ? "تاريخ الانضمام: " + new Intl.DateTimeFormat("ar", { dateStyle: "medium" }).format(date) : "تاريخ الانضمام: غير متوفر";
    const status = document.createElement("span");
    const suspended = member.isSuspended === true;
    status.className = suspended ? "member-status suspended" : "member-status active";
    status.textContent = suspended ? "المراسلة معلّقة" : "الحساب مفعّل";
    const presence = document.createElement("span");
    const lastSeen = member.lastSeen?.toDate ? member.lastSeen.toDate().getTime() : 0;
    const online = !suspended && lastSeen > 0 && (Date.now() - lastSeen) <= 120000;
    presence.className = online ? "member-presence online" : "member-presence offline";
    presence.textContent = online ? "● متصل الآن" : "○ غير متصل";
    details.append(heading, phone, joined, status, presence);
    identity.append(avatar, details);
    const actions = document.createElement("div");
    actions.className = "member-actions";
    const toggle = document.createElement("button");
    toggle.type = "button";
    toggle.className = "member-action";
    toggle.textContent = suspended ? "إعادة التفعيل" : "تعليق المراسلة";
    toggle.addEventListener("click", () => changeMemberSuspension(member.id, !suspended));
    const remove = document.createElement("button");
    remove.type = "button";
    remove.className = "member-action danger";
    remove.textContent = "حذف السجل";
    remove.addEventListener("click", () => removeMemberRecord(member.id, member.name || member.phone || "هذا العضو"));
    const message = document.createElement("button");
    message.type = "button";
    message.className = "member-action private-member-action";
    message.textContent = "مراسلة خاصة";
    message.addEventListener("click", () => openPrivateChat(member.id, member.name || "عضو"));
    actions.append(toggle, remove, message);
    card.append(identity, actions);
    area.appendChild(card);
  });
}

$("memberSearch").addEventListener("input", renderMembers);

async function changeMemberSuspension(memberId, suspended) {
  if (currentUser?.uid !== ADMIN_UID) return;
  try {
    await updateDoc(doc(db, "members", memberId), { isSuspended: suspended });
    showStatus("membersStatus", suspended ? "تم تعليق مراسلة العضو." : "تمت إعادة تفعيل مراسلة العضو.");
  } catch (error) { showStatus("membersStatus", `تعذر تحديث حالة العضو: ${error.message}`); }
}

async function removeMemberRecord(memberId, displayName) {
  if (currentUser?.uid !== ADMIN_UID) return;
  if (!confirm(`هل تريد حذف سجل العضو «${displayName}»؟ لن يؤدي هذا إلى حذف حساب تسجيل الدخول من Firebase.`)) return;
  try {
    await deleteDoc(doc(db, "members", memberId));
    showStatus("membersStatus", "تم حذف سجل العضو من قاعدة البيانات. حساب تسجيل الدخول ما زال موجودًا في Firebase Authentication.");
  } catch (error) { showStatus("membersStatus", `تعذر حذف السجل: ${error.message}`); }
}


function selectReply(id, data) {
  selectedReply = { id, text: data.text || "", name: data.name || "عضو" };
  $("replyPreviewText").textContent = selectedReply.name + ": " + selectedReply.text;
  $("replyPreview").classList.remove("hidden");
  $("messageInput").focus();
}
async function copyMessage(text) {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text);
    } else {
      const helper = document.createElement("textarea");
      helper.value = text;
      helper.style.position = "fixed";
      helper.style.opacity = "0";
      document.body.appendChild(helper);
      helper.select();
      document.execCommand("copy");
      helper.remove();
    }
    showStatus("chatStatus", "تم نسخ الرسالة.");
  } catch (error) { showStatus("chatStatus", "تعذر نسخ الرسالة على هذا الجهاز."); }
}
function clearReply() {
  selectedReply = null;
  $("replyPreview").classList.add("hidden");
  $("replyPreviewText").textContent = "";
}
$("cancelReply").addEventListener("click", clearReply);

async function editMessage(id, data) {
  if (!currentUser || (currentUser.uid !== ADMIN_UID && currentUser.uid !== data.uid)) return;
  const revised = prompt("اكتب نص الرسالة بعد التعديل:", data.text || "");
  if (revised === null) return;
  const text = revised.trim();
  if (!text) return showStatus("chatStatus", "لا يمكن حفظ رسالة فارغة.");
  if (text.length > 2000) return showStatus("chatStatus", "الحد الأقصى للرسالة 2000 حرف.");
  try { await updateDoc(doc(db, "messages", id), { text, editedAt: serverTimestamp() }); }
  catch (error) { showStatus("chatStatus", "تعذر تعديل الرسالة: " + error.message); }
}
async function removeMessage(id) {
  if (!currentUser || !confirm("هل تريد حذف هذه الرسالة نهائيًا من الدردشة؟")) return;
  try { await deleteDoc(doc(db, "messages", id)); }
  catch (error) { showStatus("chatStatus", "تعذر حذف الرسالة: " + error.message); }
}

function filterMessages() {
  const term = $("messageSearch").value.trim().toLocaleLowerCase();
  const bubbles = [...$("messages").querySelectorAll(".bubble")];
  let shown = 0;
  bubbles.forEach((bubble) => {
    const match = !term || (bubble.dataset.search || "").includes(term);
    bubble.classList.toggle("search-hidden", !match);
    if (match) shown++;
  });
  let note = $("messageSearchEmpty");
  if (term && bubbles.length && shown === 0) {
    if (!note) {
      note = document.createElement("p");
      note.id = "messageSearchEmpty";
      note.className = "empty search-empty";
      note.textContent = "لا توجد رسائل تطابق البحث ضمن آخر 100 رسالة.";
      $("messages").appendChild(note);
    }
    note.classList.remove("hidden");
  } else if (note) {
    note.classList.add("hidden");
  }
}
$("messageSearch").addEventListener("input", filterMessages);

function listenMessages() {
  if (unsubscribeMessages) unsubscribeMessages();
  const q = query(collection(db, "messages"), orderBy("createdAt", "desc"), limit(100));
  unsubscribeMessages = onSnapshot(q, (snapshot) => {
    const area = $("messages");
    area.innerHTML = "";
    if (snapshot.empty) { area.innerHTML = '<p class="empty">لا توجد رسائل بعد. كن أول من يشارك.</p>'; return; }
    [...snapshot.docs].reverse().forEach((item) => {
      const data = item.data();
      const bubble = document.createElement("div");
      bubble.className = "bubble";
      bubble.dataset.search = `${data.name || "عضو"} ${data.text || ""}`.toLocaleLowerCase();
      const avatar = document.createElement("span");
      avatar.className = "bubble-avatar";
      avatar.textContent = data.avatar || "🙂";
      const body = document.createElement("span");
      body.className = "bubble-body";
      body.textContent = data.text || "";
      if (data.replyTo && data.replyTo.text) {
        const quoted = document.createElement("div");
        quoted.className = "reply-quote";
        const quotedName = document.createElement("strong");
        quotedName.textContent = data.replyTo.name || "رسالة";
        const quotedText = document.createElement("span");
        quotedText.textContent = data.replyTo.text;
        quoted.append(quotedName, quotedText);
        bubble.appendChild(quoted);
      }
      const meta = document.createElement("small");
      meta.className = "meta";
      const sentAt = data.createdAt?.toDate ? new Intl.DateTimeFormat("ar", { hour: "2-digit", minute: "2-digit" }).format(data.createdAt.toDate()) : "";
      meta.textContent = (data.name || "عضو") + (sentAt ? " · " + sentAt : "") + (data.editedAt ? " · تم التعديل" : "");
      bubble.append(avatar, body, meta);
      const actions = document.createElement("div");
      actions.className = "message-actions";
      const reply = document.createElement("button");
      reply.type = "button";
      reply.textContent = "رد";
      reply.addEventListener("click", () => selectReply(item.id, data));
      actions.appendChild(reply);
      const copy = document.createElement("button");
      copy.type = "button";
      copy.textContent = "نسخ";
      copy.addEventListener("click", () => copyMessage(data.text || ""));
      actions.appendChild(copy);
      if (currentUser?.uid === ADMIN_UID) {
        const pin = document.createElement("button");
        pin.type = "button";
        pin.textContent = pinnedMessage?.id === item.id ? "مثبتة" : "تثبيت";
        pin.disabled = pinnedMessage?.id === item.id;
        pin.addEventListener("click", () => pinMessage(item.id, data));
        actions.appendChild(pin);
      }
      if (currentUser?.uid === ADMIN_UID || currentUser?.uid === data.uid) {
        const edit = document.createElement("button");
        edit.type = "button";
        edit.textContent = "تعديل";
        edit.addEventListener("click", () => editMessage(item.id, data));
        const remove = document.createElement("button");
        remove.type = "button";
        remove.textContent = "حذف";
        remove.className = "danger";
        remove.addEventListener("click", () => removeMessage(item.id));
        actions.append(edit, remove);
      }
      bubble.appendChild(actions);
      area.appendChild(bubble);
    });
    filterMessages();
    if (!$("messageSearch").value.trim()) area.scrollTop = area.scrollHeight;
  }, (error) => showStatus("chatStatus", error.message));
}
$("messageForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  const text = $("messageInput").value.trim();
  if (!text || !currentUser || !chatOpen) return;
  try {
    if (currentUser.uid !== ADMIN_UID) {
      const statusSnap = await getDoc(doc(db, "members", currentUser.uid));
      if (!statusSnap.exists() || statusSnap.data().isSuspended === true) {
        showStatus("chatStatus", "لا يمكنك إرسال الرسائل حاليًا. راجع إدارة القناة.");
        return;
      }
    }
    const memberSnap = await getDoc(doc(db, "members", currentUser.uid));
    const name = currentUser.uid === ADMIN_UID ? "المدير" : (memberSnap.data()?.name || "عضو");
    const avatar = currentUser.uid === ADMIN_UID ? "👑" : (memberSnap.data()?.avatar || "🙂");
    const messageData = { text, name, avatar, uid: currentUser.uid, createdAt: serverTimestamp() };
    if (selectedReply) messageData.replyTo = { id: selectedReply.id, text: selectedReply.text, name: selectedReply.name || "عضو" };
    await addDoc(collection(db, "messages"), messageData);
    $("messageInput").value = "";
    clearReply();
    showStatus("chatStatus", "");
  } catch (error) { showStatus("chatStatus", error.message); }
});
$("logoutBtn").addEventListener("click", () => signOut(auth));
