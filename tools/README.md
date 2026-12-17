# tools/

## g5b_max.py
Bağımsız metin şifreleme aracı (zstd → bit dizisi → ters çevirme → SHA-512 özeti → AES-256-GCM, anahtar PBKDF2-HMAC-SHA512 ile paroladan).
Kurulum: `pip install cryptography zstandard` (Python 3.14+ ise zstandard gerekmez).
Kullanım: `python3 tools/g5b_max.py "gizli metin"` → parola sorar, şifreli base64'ü ve geri çözümü yazar.
Vatsabun sohbet şifrelemesinden (PROTOCOL.md) bağımsızdır; sohbetler zaten AES-256-GCM + SHA-512 ile uçtan uca şifreli.
