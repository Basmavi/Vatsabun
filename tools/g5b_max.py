#!/usr/bin/env python3
"""G5B Max

Şifreleme akışı:
  METİN -> zstd (seviye 2) -> baytlar -> 8 bitlik 0/1 dizisi -> bitleri ters çevir
        -> SHA-512 özeti hesapla ve verinin başına ekle (bütünlük kontrolü)
        -> AES-256-GCM ile şifrele (anahtar: parola + PBKDF2-HMAC-SHA512)
        -> base64 çıktı
Çözme akışı bunun tam tersidir.

Not: SHA-512 tek yönlüdür (geri döndürülemez). Bu yüzden iki işte kullanılır:
  1) veri bütünlüğü özeti, 2) parolayı AES anahtarına çevirme (PBKDF2).
"""
import base64
import getpass
import hashlib
import hmac
import os
import sys

from cryptography.hazmat.primitives.ciphers.aead import AESGCM  # pip install cryptography

try:
    import zstandard as zstd  # pip install zstandard

    def _sikistir(veri: bytes, seviye: int) -> bytes:
        return zstd.ZstdCompressor(level=seviye).compress(veri)

    def _ac(veri: bytes) -> bytes:
        return zstd.ZstdDecompressor().decompress(veri)

except ImportError:  # Python 3.14+ yerleşik modül
    from compression import zstd as _z

    def _sikistir(veri: bytes, seviye: int) -> bytes:
        return _z.compress(veri, level=seviye)

    def _ac(veri: bytes) -> bytes:
        return _z.decompress(veri)


ZSTD_SEVIYE = 2
PBKDF2_TUR = 600_000
SALT_BOY, NONCE_BOY, SHA_BOY = 16, 12, 64


# ---------- 1. katman: zstd + bit + ters çevirme ----------
def bit_kodla(metin: str, seviye: int = ZSTD_SEVIYE) -> str:
    sikisik = _sikistir(metin.encode("utf-8"), seviye)
    bitler = "".join(f"{bayt:08b}" for bayt in sikisik)
    return bitler[::-1]


def bit_coz(bitler: str) -> str:
    bitler = bitler[::-1]
    if len(bitler) % 8:
        raise ValueError("Bit sayısı 8'in katı değil, veri bozuk.")
    sikisik = bytes(int(bitler[i:i + 8], 2) for i in range(0, len(bitler), 8))
    return _ac(sikisik).decode("utf-8")


# ---------- 2. katman: SHA-512 + AES-256-GCM ----------
def _anahtar(parola: str, salt: bytes) -> bytes:
    # SHA-512 tabanlı PBKDF2 -> 32 bayt = AES-256 anahtarı
    return hashlib.pbkdf2_hmac("sha512", parola.encode("utf-8"), salt, PBKDF2_TUR, dklen=32)


def sifrele(metin: str, parola: str) -> str:
    veri = bit_kodla(metin).encode("ascii")
    ozet = hashlib.sha512(veri).digest()  # 64 bayt
    salt, nonce = os.urandom(SALT_BOY), os.urandom(NONCE_BOY)
    sifreli = AESGCM(_anahtar(parola, salt)).encrypt(nonce, ozet + veri, None)
    return base64.b64encode(salt + nonce + sifreli).decode("ascii")


def coz(paket: str, parola: str) -> str:
    ham = base64.b64decode(paket)
    salt = ham[:SALT_BOY]
    nonce = ham[SALT_BOY:SALT_BOY + NONCE_BOY]
    sifreli = ham[SALT_BOY + NONCE_BOY:]
    try:
        acik = AESGCM(_anahtar(parola, salt)).decrypt(nonce, sifreli, None)
    except Exception:
        raise ValueError("Parola yanlış ya da veri bozuk.")
    ozet, veri = acik[:SHA_BOY], acik[SHA_BOY:]
    if not hmac.compare_digest(ozet, hashlib.sha512(veri).digest()):
        raise ValueError("SHA-512 özeti uyuşmuyor, veri değiştirilmiş.")
    return bit_coz(veri.decode("ascii"))


def main() -> None:
    if len(sys.argv) > 1:
        metin = " ".join(sys.argv[1:])
    else:
        metin = input("Metin: ")
    parola = getpass.getpass("Parola: ")

    paket = sifrele(metin, parola)
    geri = coz(paket, parola)

    print(f"Şifreli (base64): {paket}")
    print(f"Geri dönüşüm    : {geri}")
    print("Doğrulama       :", "BAŞARILI" if geri == metin else "HATA")


if __name__ == "__main__":
    main()
