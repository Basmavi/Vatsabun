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
- **Parolanı unutursan** eski mesajlar kurtarılamaz (anahtar yedeği parolayla açılır). Parola sıfırlama yoktur.
- Gruptan çıkarılan biri eski sohbet anahtarını bilir; sunucu ona yeni mesaj vermez ama anahtar döndürme (rotation) yoktur.
- Sunucu işletmecisi teorik olarak bir kullanıcının açık anahtarını değiştirip araya girebilir; bunu fark etmenin yolu sohbet bilgisindeki **güvenlik kodunu** karşılaştırmaktır.
- Mesaj zaman damgası ve gönderen bilgisi şifreli değildir (sunucunun düzgün yönlendirmesi için).
