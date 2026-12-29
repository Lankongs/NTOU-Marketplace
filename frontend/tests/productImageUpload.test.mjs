import test from "node:test";
import assert from "node:assert/strict";
import { compressImageFile, validateImageFile } from "../javascripts/product/productImageUpload.js";

test("靜態 WebP 才能進入壓縮流程，避免動畫只剩第一幀", async () => {
  const bytes = Buffer.alloc(30);
  bytes.write("RIFF");
  bytes.writeUInt32LE(22, 4);
  bytes.write("WEBPVP8X", 8);
  bytes.writeUInt32LE(10, 16);
  bytes[20] = 2;
  await assert.rejects(validateImageFile(new Blob([bytes], { type: "image/webp" })), /WebP/);
});

const limit = 5 * 1024 * 1024;
test("畫布壓縮結果超過 5 MB 時不可送出", async t => {
  const previous = { document: globalThis.document, bitmap: globalThis.createImageBitmap };
  t.after(() => {
    if (previous.document) globalThis.document = previous.document;
    else delete globalThis.document;
    if (previous.bitmap) globalThis.createImageBitmap = previous.bitmap;
    else delete globalThis.createImageBitmap;
  });
  globalThis.createImageBitmap = async () => ({ width: 4000, height: 1000, close() {} });
  globalThis.document = { createElement: () => ({
    getContext: () => ({ drawImage() {} }),
    toBlob: done => done(new Blob([new Uint8Array(5 * 1024 * 1024 + 1)], { type: "image/webp" }))
  }) };
  await assert.rejects(compressImageFile(new Blob([png], { type: "image/png" })), /5 MB/);
});

test("拒絕動畫 PNG 的控制區塊", async () => {
  const chunk = Buffer.alloc(20);
  chunk.writeUInt32BE(8, 0);
  chunk.write("acTL", 4);
  const animated = new Blob([png.subarray(0, 33), chunk, png.subarray(33)], { type: "image/png" });
  await assert.rejects(validateImageFile(animated), /PNG/);
});

const png = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=", "base64");
const webp = Buffer.from("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA", "base64");

test("原檔 5 MB 可接受，多一個位元組及空檔在壓縮前拒絕", async () => {
  const file = bytes => new Blob([png, new Uint8Array(bytes - png.length)], { type: "image/png" });
  await validateImageFile(file(limit));
  await assert.rejects(compressImageFile(file(limit + 1)), /5 MB/);
  await assert.rejects(compressImageFile(new Blob([])), /空白/);
});

test("以內容核對 JPEG、PNG、WebP，拒絕偽裝格式與錯誤的 WebP 長度", async () => {
  await validateImageFile(new Blob([png], { type: "image/png" }));
  await validateImageFile(new Blob([webp], { type: "image/webp" }));
  // 一像素 JPEG 測試資料。瀏覽器解碼失敗另由下一個測試模擬。
  const jpeg = Buffer.from("/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBT/wAARCAABAAEDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRopKjM0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8qqKKKAP/2Q==", "base64");
  await validateImageFile(new Blob([jpeg], { type: "image/jpeg" }));
  for (const data of ["GIF89a", "<svg/>", "hello", png, webp]) {
    await assert.rejects(compressImageFile(new Blob([data], { type: "image/jpeg" })), /格式不符/);
  }
  await assert.rejects(validateImageFile(new Blob([webp.subarray(0, -1)], { type: "image/webp" })), /格式不符/);
});

test("符合檔頭但瀏覽器解碼失敗的圖片不可上傳", async t => {
  const previous = globalThis.createImageBitmap;
  t.after(() => {
    if (previous) globalThis.createImageBitmap = previous;
    else delete globalThis.createImageBitmap;
  });
  globalThis.createImageBitmap = async () => { throw new Error("decode failed"); };
  await assert.rejects(compressImageFile(new Blob([Uint8Array.of(255, 216, 255, 224)],
    { type: "image/jpeg" })), /解碼/);
  await assert.rejects(compressImageFile(new Blob([png.subarray(0, 8)], { type: "image/png" })), /解碼/);
});
