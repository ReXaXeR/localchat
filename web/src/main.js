import * as matrix from "matrix-js-sdk";
import "@fontsource/manrope/400.css";
import "@fontsource/manrope/500.css";
import "@fontsource/manrope/700.css";
import "@fontsource/manrope/800.css";
import "@fontsource/ibm-plex-mono/400.css";
import "@fontsource/ibm-plex-mono/500.css";
import { IndexedDBStore } from "matrix-js-sdk/lib/store/indexeddb.js";
import { mediaDownloadUrl } from "./media.js";
import "./style.css";

const root = document.querySelector("#app");
const sessionKey = "localchat-session-v1";
let client;
let currentRoomId = null;
let busy = false;
let ready = false;
let replyTo = null;

function element(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function message(text, bad = false) {
  const node = document.querySelector("#notice");
  if (!node) return;
  node.textContent = text;
  node.className = bad ? "notice error" : "notice";
}

function errorText(error) {
  if (error?.errcode === "M_FORBIDDEN") return "Доступ запрещён. Проверьте имя и пароль.";
  if (error?.errcode === "M_USER_IN_USE") return "Это имя уже занято.";
  if (error?.name === "TypeError" && /fetch|network/i.test(error.message || "")) return "Сервер недоступен. Проверьте локальную сеть.";
  if (error?.name === "TypeError") return `Ошибка браузерного клиента: ${error.message}`;
  return error?.message || "Операция не выполнена";
}

async function run(action) {
  if (busy) return;
  busy = true;
  document.querySelectorAll("button").forEach((button) => { button.disabled = true; });
  message("Выполняется…");
  try {
    await action();
    message("");
  } catch (error) {
    console.error(error);
    message(errorText(error), true);
  } finally {
    busy = false;
    document.querySelectorAll("button").forEach((button) => { button.disabled = false; });
  }
}

async function request(path, body) {
  const response = await fetch(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
  const data = await response.json().catch(() => ({}));
  return { response, data };
}

async function register(username, password) {
  const path = "/_matrix/client/v3/register";
  const base = { username, password, auth: { type: "m.login.dummy" } };
  let result = await request(path, base);
  if (result.response.status === 401 && result.data.session) {
    result = await request(path, { ...base, auth: { ...base.auth, session: result.data.session } });
  }
  if (!result.response.ok) throw new Error(result.data.error || "Регистрация не удалась");
}

async function login(username, password, create) {
  if (!/^[a-z0-9._=-]{3,32}$/.test(username)) throw new Error("Имя: 3–32 латинских символа или цифры");
  if (create && password.length < 8) throw new Error("Пароль должен содержать не менее 8 символов");
  if (create) await register(username, password);
  const { response, data } = await request("/_matrix/client/v3/login", {
    type: "m.login.password", identifier: { type: "m.id.user", user: username }, password,
    initial_device_display_name: "LocalChat Browser",
  });
  if (!response.ok) throw Object.assign(new Error(data.error || "Не удалось войти"), data);
  const session = { accessToken: data.access_token, userId: data.user_id, deviceId: data.device_id };
  localStorage.setItem(sessionKey, JSON.stringify(session));
  await connect(session);
}

function renderLogin() {
  root.innerHTML = `
    <main class="entry">
      <div class="entry-mark" aria-hidden="true"><span></span><span></span><span></span></div>
      <div class="entry-copy"><p class="eyebrow">Локальная сеть · свой сервер</p><h1>LocalChat</h1>
        <p class="intro">Разговор остаётся рядом. Откройте этот адрес на другом устройстве в той же сети.</p>
        <div class="server-card"><span class="live-dot"></span><div><small>Адрес чата</small><strong id="share-address"></strong></div><button id="copy-address" class="icon-button" type="button">Копировать</button></div>
      </div>
      <form id="login-form" class="entry-form"><h2 id="form-title">Вход</h2>
        <label>Имя пользователя<input name="username" autocomplete="username" required minlength="3" maxlength="32" placeholder="например, alex" /></label>
        <label>Пароль<input name="password" type="password" autocomplete="current-password" required placeholder="Ваш пароль" /></label>
        <button class="primary" type="submit" id="submit-auth">Войти</button>
        <button type="button" class="text-button" id="toggle-auth">Создать аккаунт</button>
        <p class="form-hint">Этот чат работает по HTTP. Используйте только доверенную локальную сеть: пароль, сообщения и файлы передаются без шифрования.</p>
        <p id="notice" class="notice" role="status"></p>
      </form>
    </main>`;
  let create = false;
  document.querySelector("#share-address").textContent = location.origin;
  document.querySelector("#copy-address").onclick = () => run(async () => { await navigator.clipboard.writeText(location.origin); message("Адрес скопирован"); });
  document.querySelector("#toggle-auth").onclick = () => {
    create = !create;
    document.querySelector("#form-title").textContent = create ? "Новый аккаунт" : "Вход";
    document.querySelector("#submit-auth").textContent = create ? "Зарегистрироваться" : "Войти";
    document.querySelector("#toggle-auth").textContent = create ? "Уже есть аккаунт" : "Создать аккаунт";
    document.querySelector('[name="password"]').autocomplete = create ? "new-password" : "current-password";
  };
  document.querySelector("#login-form").onsubmit = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(() => login(String(form.get("username")).trim(), String(form.get("password")), create));
  };
}

async function connect(session) {
  if (!window.indexedDB) throw new Error("Браузер не поддерживает локальное хранилище чата");
  const dbName = `localchat-${session.userId.replace(/[^a-z0-9]/gi, "_")}`;
  const store = new IndexedDBStore({ indexedDB: window.indexedDB, localStorage: window.localStorage, dbName });
  client = matrix.createClient({
    baseUrl: location.origin, accessToken: session.accessToken, userId: session.userId,
    deviceId: session.deviceId, store,
  });
  await store.startup();
  client.on(matrix.ClientEvent.Sync, (state) => {
    ready = state === "PREPARED" || state === "SYNCING";
    const status = document.querySelector("#connection");
    if (status) status.textContent = ready ? "В сети" : "Соединение потеряно · повторяем";
    renderRooms();
    if (currentRoomId && client.getRoom(currentRoomId) && !document.querySelector("#messages")) renderConversation();
    renderMessages();
  });
  client.on(matrix.ClientEvent.Room, renderRooms);
  client.on(matrix.RoomEvent.MyMembership, renderRooms);
  client.on(matrix.RoomEvent.Timeline, (event, room, toStart) => {
    if (!toStart && event.getType() === "m.room.message" && event.getSender() !== client.getUserId() && document.hidden && window.Notification?.permission === "granted") {
      try { new Notification(room.name || "LocalChat", { body: "Новое сообщение" }); } catch {}
    }
    renderRooms();
    if (room.roomId === currentRoomId) renderMessages();
  });
  client.on(matrix.RoomEvent.LocalEchoUpdated,renderMessages);
  renderApp();
  await client.startClient({ initialSyncLimit: 40 });
}

function renderApp() {
  root.innerHTML = `
    <main class="shell">
      <aside class="sidebar" id="sidebar">
        <header class="sidebar-head"><div class="brand"><span class="brand-signal" aria-hidden="true"><i></i><i></i><i></i></span><span>LocalChat</span></div><small id="connection">Подключение…</small></header>
        <div class="account"><span class="avatar" id="my-avatar"></span><div><small>Вы вошли как</small><strong id="my-name"></strong></div><button id="logout" class="subtle-button" type="button">Выйти</button></div>
        <div class="rooms-heading"><h2>Беседы</h2><button id="new-room" class="round-button" type="button" aria-label="Новая беседа">＋</button></div>
        <div id="rooms" class="rooms"></div>
        <div class="sidebar-footer"><small>Локальный HTTP · без шифрования</small></div>
      </aside>
      <section class="conversation" id="conversation"><div class="empty-chat"><span class="empty-orbit" aria-hidden="true">●</span><h2>Выберите беседу</h2><p>Или создайте новую и пригласите людей с этого сервера.</p></div></section>
    </main>
    <dialog id="room-dialog"><form method="dialog"><button class="dialog-close" value="cancel" aria-label="Закрыть">×</button><p class="eyebrow">Новая беседа</p><h2>Кого пригласить?</h2>
      <label>Название группы<input name="name" placeholder="Необязательно для личного чата" /></label>
      <label>Участники<input name="people" required placeholder="alex, maria или полный Matrix ID" /></label>
      <p class="form-hint">Укажите несколько имён через запятую для группы. Сообщения будут доступны серверу и участникам локальной сети с доступом к трафику.</p>
      <button class="primary" id="create-room" value="create">Создать чат</button></form></dialog>
    <div id="notice" class="notice floating" role="status"></div>`;
  const user = client.getUserId();
  document.querySelector("#my-name").textContent = user;
  document.querySelector("#my-avatar").textContent = user.substring(1, 2).toUpperCase();
  document.querySelector("#logout").onclick = () => { client.stopClient(); client = null; localStorage.removeItem(sessionKey); currentRoomId = null; renderLogin(); };
  document.querySelector("#new-room").onclick = () => document.querySelector("#room-dialog").showModal();
  document.querySelector("#room-dialog form").onsubmit = (event) => {
    if (event.submitter?.value !== "create") return;
    event.preventDefault();
    run(async () => {
      const data = new FormData(event.currentTarget);
      const entries = String(data.get("people")).split(/[\s,]+/).filter(Boolean);
      const domain = client.getUserId().split(":").slice(1).join(":");
      const invite = [...new Set(entries.map((entry) => entry.includes(":") ? entry : `@${entry.replace(/^@/, "").toLowerCase()}:${domain}`))];
      if (!invite.length) throw new Error("Укажите хотя бы одного участника");
      for (const userId of invite) {
        try { await client.getProfileInfo(userId); }
        catch (error) {
          if (error.errcode === "M_NOT_FOUND") throw new Error(`Пользователь ${userId} не найден. Проверьте имя аккаунта.`);
          throw error;
        }
      }
      const isDirect = invite.length === 1;
      const result = await client.createRoom({ name: isDirect ? undefined : String(data.get("name")).trim() || "Группа", invite, is_direct: isDirect,
        visibility: "private", preset: "trusted_private_chat" });
      document.querySelector("#room-dialog").close();
      currentRoomId = result.room_id;
      renderRooms();
      renderConversation();
    });
  };
  renderRooms();
  renderConversation();
}

function renderRooms() {
  const holder = document.querySelector("#rooms");
  if (!holder || !client) return;
  holder.replaceChildren();
  const rooms = client.getRooms().filter((room) => ["join", "invite"].includes(room.getMyMembership()));
  rooms.sort((a, b) => (b.getLiveTimeline().getEvents().at(-1)?.getTs() || 0) - (a.getLiveTimeline().getEvents().at(-1)?.getTs() || 0));
  if (!rooms.length) holder.append(element("p", "empty-rooms", ready ? "Бесед пока нет. Создайте первую." : "Загружаем беседы…"));
  for (const room of rooms) {
    const invited = room.getMyMembership() === "invite";
    const button = element("button", `room-row${room.roomId === currentRoomId ? " selected" : ""}`);
    button.type = "button";
    const icon = element("span", "room-avatar", (room.name || "Ч").substring(0, 1).toUpperCase());
    const info = element("span", "room-info");
    info.append(element("strong", "", room.name || room.roomId), element("small", "", invited ? "Приглашение · нажмите, чтобы принять" : isEncryptedRoom(room) ? "Старая зашифрованная беседа · только просмотр" : room.getLiveTimeline().getEvents().at(-1)?.getContent()?.body || "Обычный чат"));
    button.append(icon, info);
    const count = room.getUnreadNotificationCount();
    if (count) button.append(element("strong","unread",String(count)));
    button.onclick = () => run(async () => {
      if (invited) await client.joinRoom(room.roomId);
      currentRoomId = room.roomId;
      document.querySelector("#sidebar").classList.add("mobile-hidden");
      renderRooms();
      renderConversation();
    });
    holder.append(button);
  }
}

function isEncryptedRoom(room) {
  return Boolean(room.currentState.getStateEvents("m.room.encryption", ""));
}

function renderConversation() {
  const holder = document.querySelector("#conversation");
  if (!holder || !client) return;
  const room = currentRoomId && client.getRoom(currentRoomId);
  if (!room) {
    holder.innerHTML = `<div class="empty-chat"><span class="empty-orbit" aria-hidden="true">●</span><h2>Выберите беседу</h2><p>Или создайте новую и пригласите людей с этого сервера.</p></div>`;
    return;
  }
  replyTo = null;
  const encrypted = isEncryptedRoom(room);
  holder.innerHTML = `<header class="chat-head"><button class="back-button" id="back-to-rooms" aria-label="К беседам">←</button><span class="room-avatar" id="chat-avatar"></span><div><h2 id="chat-name"></h2><small id="chat-type"></small></div></header>
    <div id="messages" class="messages"></div>${encrypted ? '<p class="form-hint">Эта беседа была зашифрована в старой версии. В HTTP-версии её сообщения недоступны. Создайте новую беседу.</p>' : '<form id="composer" class="composer"><label class="file-button" title="Прикрепить файл">＋<input id="attachment" type="file" hidden /></label><input id="draft" autocomplete="off" placeholder="Написать сообщение" aria-label="Сообщение" /><button class="send-button" type="submit" aria-label="Отправить">↑</button></form>'}`;
  document.querySelector("#chat-name").textContent = room.name || room.roomId;
  document.querySelector("#chat-avatar").textContent = (room.name || "Ч").substring(0, 1).toUpperCase();
  document.querySelector("#chat-type").textContent = encrypted ? "Старая зашифрованная беседа" : "Локальный HTTP · без шифрования";
  document.querySelector("#back-to-rooms").onclick = () => { currentRoomId = null; document.querySelector("#sidebar").classList.remove("mobile-hidden"); renderRooms(); renderConversation(); };
  if (encrypted) { renderMessages(); return; }
  const search = element("input","history-search");
  search.type="search"; search.placeholder="Поиск в загруженных сообщениях";
  search.oninput=renderMessages;
  document.querySelector(".chat-head").append(search);
  const composer=document.querySelector("#composer");
  const cancel=element("button","reply-cancel");
  cancel.type="button"; cancel.hidden=true;
  cancel.onclick=()=>{replyTo=null;cancel.hidden=true;};
  composer.prepend(cancel);
  if (navigator.mediaDevices?.getUserMedia && window.MediaRecorder) {
    const mic=element("button","download-button","Микрофон");
    mic.type="button"; composer.append(mic);
    let recorder;
    mic.onclick=()=>run(async()=>{
      if(recorder?.state==="recording"){ recorder.stop();return; }
      const stream=await navigator.mediaDevices.getUserMedia({audio:true});
      const close=()=>stream.getTracks().forEach(track=>track.stop());
      try {
        const parts=[];
        recorder=new MediaRecorder(stream);
        recorder.ondataavailable=e=>parts.push(e.data);
        recorder.onstop=()=>{
          close(); mic.textContent="Микрофон";
          if(mic.isConnected && parts.length && confirm("Отправить голосовое сообщение?"))
            sendAttachment(room,new File(parts,"voice."+(recorder.mimeType.includes("mp4")?"mp4":"webm"),{type:recorder.mimeType})).catch(e=>message(errorText(e),true));
        };
        recorder.start(); mic.textContent="Стоп";
        const active=recorder;
        const watch=setInterval(()=>{if(active.state!=="recording" || !mic.isConnected){clearInterval(watch);close();}},500);
        setTimeout(()=>{if(active.state==="recording")active.stop()},120000);
      } catch(e){close();throw e;}
    });
  }
  document.querySelector("#composer").onsubmit = (event) => {
    event.preventDefault();
    const field = document.querySelector("#draft");
    const body = field.value.trim();
    if (!body) return;
    run(async () => { const payload={msgtype:"m.text",body};
      if(replyTo) payload["m.relates_to"]={"m.in_reply_to":{event_id:replyTo}};
      await client.sendEvent(room.roomId,"m.room.message",payload);
      if(field.value.trim()===body) field.value="";
      cancel.click(); });
  };
  document.querySelector("#attachment").onchange = (event) => {
    const file = event.target.files?.[0];
    if (file) run(() => sendAttachment(room, file));
    event.target.value = "";
  };
  renderMessages();
}

function renderMessages() {
  const holder = document.querySelector("#messages");
  if (!holder || !client || !currentRoomId) return;
  const room = client.getRoom(currentRoomId);
  if (!room) return;
  const bottom=holder.scrollHeight-holder.scrollTop-holder.clientHeight<60;
  const previous=holder.scrollTop;
  holder.replaceChildren();
  const query=document.querySelector(".history-search")?.value.toLowerCase()||"";
  const timeline=room.getLiveTimeline().getEvents();
  const events = room.getLiveTimeline().getEvents().filter((event) => event.getType() === "m.room.message" || event.getType() === "m.room.encrypted");
  if (!events.length) holder.append(element("p", "empty-messages", "Здесь пока тихо. Напишите первое сообщение."));
  const latest=events.at(-1);
  if(latest && !latest.status && bottom && !query && !document.hidden && room.getUnreadNotificationCount() && !room.hasUserReadEvent(client.getUserId(),latest.getId())) client.sendReadReceipt(latest).catch(()=>{});
  for (const event of events) {
    if(query && !String(event.getContent().body||"").toLowerCase().includes(query))continue;
    const content = event.getContent();
    const own = event.getSender() === client.getUserId();
    const item = element("article", `bubble${own ? " own" : ""}`);
    item.append(element("span", "sender", own ? "Вы" : event.getSender() || "Участник"));
    const parent=content["m.relates_to"]?.["m.in_reply_to"]?.event_id;
    if(parent)item.append(element("small","quote",String(room.findEventById(parent)?.getContent()?.body||"Ответ на сообщение").slice(0,100)));
    if(!isEncryptedRoom(room) && !event.status){
      const reply=element("button","mini","Ответить");
      reply.onclick=()=>{replyTo=event.getId();const cancel=document.querySelector(".reply-cancel");cancel.hidden=false;cancel.textContent="× "+String(content.body||"").slice(0,16);document.querySelector("#draft").focus();};
      const reactions=timeline.filter(e=>e.getType()==="m.reaction" && e.getContent()["m.relates_to"]?.event_id===event.getId() && e.getContent()["m.relates_to"]?.key==="👍");
      const like=element("button","mini","👍 "+(reactions.length||""));
      like.onclick=()=>run(async()=>{
        const mine=reactions.find(e=>e.getSender()===client.getUserId());
        if(mine)await client.redactEvent(room.roomId,mine.getId());
        else await client.sendEvent(room.roomId,"m.reaction",{"m.relates_to":{rel_type:"m.annotation",event_id:event.getId(),key:"👍"}});
      });
      item.append(reply,like);
    }
    if(event.status==="not_sent"){
      const retry=element("button","mini","Повторить отправку");
      retry.onclick=()=>run(()=>client.resendEvent(event,room));item.append(retry);
    }
    item.append(element("p", "body", event.getType() === "m.room.encrypted" ? "Зашифрованное сообщение недоступно в HTTP-версии." : content.body || "Вложение"));
    if (content.file || content.url) {
      const download = element("button", "download-button", content.msgtype === "m.image" ? "Открыть изображение" : "Скачать файл");
      download.type = "button";
      download.onclick = () => run(() => downloadAttachment(content));
      item.append(download);
    }
    item.append(element("time", "time", new Date(event.getTs()).toLocaleTimeString("ru", { hour: "2-digit", minute: "2-digit" })));
    holder.append(item);
  }
  holder.scrollTop = bottom ? holder.scrollHeight : previous;
}

async function sendAttachment(room, file) {
  if (file.size > 50 * 1024 * 1024) throw new Error("Файл больше 50 МБ. Выберите файл поменьше.");
  const result = await client.uploadContent(file, { type: file.type || "application/octet-stream", includeFilename: false });
  await client.sendEvent(room.roomId, "m.room.message", { msgtype: file.type.startsWith("image/") ? "m.image" : file.type.startsWith("audio/") ? "m.audio" : "m.file", body: file.name,
    url: result.content_uri, info: { mimetype: file.type || "application/octet-stream", size: file.size } });
}

async function downloadAttachment(content) {
  if (content.file) throw new Error("Старое зашифрованное вложение недоступно в HTTP-версии.");
  const uri = content.url;
  const response = await fetch(mediaDownloadUrl(uri), { headers: { Authorization: `Bearer ${client.getAccessToken()}` } });
  if (!response.ok) throw new Error(`Не удалось скачать файл: HTTP ${response.status}`);
  const bytes = await response.arrayBuffer();
  const blob = new Blob([bytes], { type: content.info?.mimetype || "application/octet-stream" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = content.body || "attachment";
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
}

renderLogin();
const saved = localStorage.getItem(sessionKey);
if (saved) run(async () => {
  try { await connect(JSON.parse(saved)); }
  catch (error) {
    client?.stopClient();
    client = null;
    renderLogin();
    throw error;
  }
});
