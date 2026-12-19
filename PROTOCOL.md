# Vatsabun şifreleme protokolü (v2: AES-256 · SHA-512 · P-384)

Sunucu **yalnızca şifreli veri** saklar. Aşağıdaki her şey istemcide (Android) yapılır;
`server/test/protocol.js` (Node) ve `android/.../Crypto.kt` (Kotlin) bu protokolün iki uygulamasıdır ve
birbirlerinin çıktısını çözerek test edilmiştir.

| Amaç | Algoritma |
|---|---|
| Parola → giriş sırrı | PBKDF2-HMAC-**SHA-512**, 100 000 tur, tuz `vatsabun:auth:v2:<eposta küçük harf>`, 64 bayt → hex (128 hane). Sunucuya **bu** gider, parolanın kendisi gitmez. Sunucu bunu ayrıca scrypt ile saklar. |
| Özel anahtar yedeği | PBKDF2-HMAC-SHA-512(parola, rastgele 16 bayt tuz, 100 000 tur, 32 bayt) → **AES-256-GCM**. Biçim: `v2.<tuz>.<iv>.<şifreli>` (base64). Yeni cihazda giriş yapınca parolayla açılır. |
| Kimlik anahtarı | ECDH **P-384**. Açık anahtar SPKI (DER, base64), özel anahtar PKCS#8. |
| Sohbet anahtarı | Rastgele 32 bayt (**AES-256**). Sohbeti kuran üretir. |
| Anahtar sarma | `ortak = ECDH(benimÖzel, onunAçık)`; `kw = HKDF-SHA-512(ortak, tuz=64×0x00, info="vatsabun:keywrap:v2")[0..32]`; `base64(iv12 ‖ AES-256-GCM(kw, sohbetAnahtarı))`. Her üye için ayrı sarılır; sarmayı yapanın kimliği `wrappedBy` ile saklanır. |
| Mesaj | **G5B Max katmanı** + AES-256-GCM. Düz metin (JSON: `{"t":"text","text":…}` veya `{"t":"file","id","name","mime","size","sha"}`) → UTF-8 → zstd(seviye 2) → her bayt 8 bitlik ASCII `0`/`1` → dizi ters çevrilir → `SHA-512(bitler) ‖ bitler` → AES-256-GCM (sohbet anahtarı, rastgele 12 bayt IV, **AAD = `sohbetId|göndericiId`**). Çözerken özet doğrulanır, sonra tersi uygulanır. Bit dizisi veriyi ~8 kat büyütür; sunucu sınırı buna göre ayarlıdır (ct ≤ 200000 base64 karakter). |
| Dosya | `iv12 ‖ AES-256-GCM(sohbetAnahtarı, dosya, AAD=sohbetId|file)`. Şifreli bloğun **SHA-512**'si yükleme başlığında (`x-sha512`) gönderilir, sunucu doğrular; alıcı da mesajdaki `sha` ile doğrular. |
| Güvenlik kodu | `SHA-512(sıralı(açıkAnahtarA, açıkAnahtarB) birleşimi)` ilk 16 bayt, 4'lü gruplar. İki kişi aynı kodu görmeli. |
| Oturum token'ı | `HMAC-SHA-512` imzalı, 60 gün. |

## Sunucunun gördükleri / göremedikleri
- Görür: e-posta, ad, (varsa) telefon, kim kiminle sohbet ediyor, mesaj zamanı, şifreli bloğun boyutu.
- Göremez: mesaj ve dosya içeriği, dosya adı, parola, özel anahtar (yalnız parolayla şifreli yedeğini tutar).

## Bilinen sınırlar
- **Parolanı unutursan:** e-posta kodu + **kurtarma anahtarı** (25 karakter, istemcide üretilir; özel anahtar yedeği bununla ayrıca şifrelenir) ile her şey geri gelir. Anahtar yoksa hesap yeni kimlikle sıfırlanır; eski mesajlar okunamaz ve kullanıcı eski sohbetlerden çıkarılır.
- Gruptan çıkarılan biri eski sohbet anahtarını bilir; sunucu ona yeni mesaj vermez ama anahtar döndürme (rotation) yoktur.
- Sunucu işletmecisi teorik olarak bir kullanıcının açık anahtarını değiştirip araya girebilir; bunu fark etmenin yolu sohbet bilgisindeki **güvenlik kodunu** karşılaştırmaktır.
- Mesaj zaman damgası ve gönderen bilgisi şifreli değildir (sunucunun düzgün yönlendirmesi için).

## Mesaj işlemleri (v2 eki)
- `PUT /api/chats/:id/messages/:mid` `{iv,ct}`: gönderen, yalnız metin mesajı düzenler; WS `message_edit`.
- `DELETE /api/chats/:id/messages/:mid`: gönderen herkesten siler (iv/ct boşaltılır, `deletedAt`); WS `message_delete`.
- `PUT /api/chats/:id/pin` `{messageId|null}`: sohbette tek sabit mesaj; WS `pin`.
- Yanıt: şifreli yükün içinde `"re":{id,who,text}` (sunucu görmez). Sesli mesaj: `audio/mp4` dosya + yükte `"dur"` (sn, en fazla 300).

## v1.1 eki: telefonla giriş ve hesap kurtarma
- `POST /api/auth/lookup {phone}` → `{email}` (parola türetmek için e-posta gerekir; hız sınırlı).
- `POST /api/auth/recover/request {email}` → kod gönderir (hesap var mı belli etmez).
- `POST /api/auth/recover/check {email,code}` → 15 dk'lık tek kullanımlık jeton + `recoveryBackup`.
- `POST /api/auth/recover/finish {token,password,encPrivateKey[,publicKey]}`: `publicKey` yoksa kimlik korunur, varsa sıfırlanır.
- `PUT /api/me/recovery {recoveryBackup}`: kurtarma anahtarıyla şifreli özel anahtar (`v2.…` biçimi).

## Arama sinyalleşmesi (v2.0)

WebSocket: `{type:'call', chatId, callId, kind, video, data}`; `kind`: invite, accept, reject, end, busy, offer, answer, ice, video. Yalnız `direct` sohbette, iki üye arasında iletilir. Karşı taraf çevrimdışıysa `invite` için gönderene `unreachable` döner. `GET /api/calls/ice` STUN/TURN listesini verir. Medya sunucudan geçmez.

## v2.1 uçları
`PUT/DELETE /api/me/avatar`, `GET /api/avatars/user/:id`, `PUT/DELETE /api/chats/:id/avatar`, `GET /api/avatars/chat/:id`;
`GET/PUT /api/me/privacy` (visibility: everyone|contacts|selected + allow listesi); `PUT /api/me/security` (twoFactor);
giriş 2FA: `POST /api/auth/login` -> 202 `{challengeId, needsPhone, phoneSkipped}`, sonra `POST /api/auth/login/2fa`;
durumlar: `POST /api/statuses`, `POST /api/statuses/photo`, `GET /api/statuses`, `GET /api/statuses/:id/media`, `POST /api/statuses/:id/view`, `GET /api/statuses/:id/views`, `DELETE /api/statuses/:id`;
topluluklar: `/api/communities` (+ `/groups`, `/groups/:chatId/request`, `/requests`).
