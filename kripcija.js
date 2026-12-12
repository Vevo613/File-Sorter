const MAGIC = new Uint8Array([70, 83, 69, 49]);
const ITERATIONS = 250000;
const CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

function cryptoReady() {
  return !!(window.crypto && window.crypto.subtle);
}

async function deriveKey(password, salt) {
  const base = await crypto.subtle.importKey(
    "raw", new TextEncoder().encode(password), "PBKDF2", false, ["deriveKey"]);
  return crypto.subtle.deriveKey(
    { name: "PBKDF2", salt, iterations: ITERATIONS, hash: "SHA-256" },
    base, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
}

async function encryptFile(file, password) {
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const key = await deriveKey(password, salt);
  const data = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, await file.arrayBuffer());
  return new Blob([MAGIC, salt, iv, data], { type: "application/octet-stream" });
}

async function decryptFile(file, password) {
  const bytes = new Uint8Array(await file.arrayBuffer());
  if (bytes.length < 48 || !MAGIC.every((b, i) => bytes[i] === b)) {
    throw new Error("This file was not encrypted with File sorter online.");
  }
  const salt = bytes.slice(4, 20);
  const iv = bytes.slice(20, 32);
  const key = await deriveKey(password, salt);
  try {
    const data = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, key, bytes.slice(32));
    return new Blob([data]);
  } catch (_) {
    throw new Error("Wrong password or the file is damaged.");
  }
}

function randomPassword(length = 20) {
  const bytes = crypto.getRandomValues(new Uint8Array(length));
  return Array.from(bytes, b => CHARS[b % 64]).join("");
}

function saveBlob(blob, name) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = name;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
