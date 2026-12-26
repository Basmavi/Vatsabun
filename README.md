# Vatsabun

WhatsApp tarzı, uçtan uca şifreli mesajlaşma uygulaması. Android uygulaması (Kotlin + Jetpack Compose) ve sunucu (Node.js + PostgreSQL + WebSocket, Docker ile; Render, Google Cloud veya herhangi bir VPS).

- Hesap **e-posta** ile açılır (6 haneli doğrulama kodu). **Telefon isteğe bağlı**; girersen insanlar seni numarayla da bulur.
- Aynı ağda olmanız gerekmez: mesajlar internet üzerinden sunucuya gider, karşı taraf nerede olursa olsun anında alır.
- Birebir sohbet, **grup** (yönetici, üye ekleme/çıkarma), dosya gönderme (25 MB), yazıyor…, çevrimiçi, okundu (✓✓), bildirimler, arka planda bağlı kalma.
- Mesajlar ve dosyalar cihazda **AES-256-GCM** ile şifrelenir, **SHA-512** ile doğrulanır; anahtar değişimi ECDH **P-384**. Ayrıntı: `PROTOCOL.md`.
- Arayüz: WhatsApp düzeni + Adayış Bağlantı tarzı "Bilgiler" sekmesi, logodaki yeşil→turuncu renkler. Açık / koyu / sistem teması.

```
vatsabun/
├─ android/                      Android uygulaması
├─ server/                       Sunucu (+ Dockerfile + testler)
├─ render.yaml                   Render Blueprint (web servisi)
├─ docker-compose.yml            Veritabanı + sunucu + HTTPS (Caddy)
├─ Caddyfile, .env.example
├─ KURULUM.md                    ← baştan sona kurulum rehberi (buradan başla)
├─ tools/                        g5b_max.py (bağımsız araç; aynı G5B katmanı sohbet mesajlarında da kullanılır)
├─ PROTOCOL.md                   şifreleme protokolü
└─ .github/workflows/vatsabun.yml   GitHub Actions: zip açar, APK+IPA derler, sürüm yayınlar
```

## Yerelde sunucu denemek
```bash
cd server && npm install
npm test                      # 9 uçtan uca test (PGlite ile; TEST_DATABASE_URL verirsen gerçek Postgres ile)
npm start                     # DATABASE_URL yoksa bellek içi veritabanıyla çalışır
```
Ortam değişkenleri: `DATABASE_URL`, `PGSSL=disable`, `JWT_SECRET`, `BREVO_API_KEY`, `MAIL_FROM`, `RESEND_API_KEY`, `MAX_FILE_MB` (varsayılan 25).

## Kapsam dışı / sonraya
İnternetsiz (Bluetooth/Wi-Fi Direct) yakın mesajlaşma, sesli/görüntülü arama, FCM ile anlık bildirim (şu an bildirimler arka plan bağlantısıyla gelir; pil tasarrufu servisi öldürürse gecikebilir), parola sıfırlama, resim önizlemesi.
