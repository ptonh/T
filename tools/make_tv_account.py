#!/usr/bin/env python3
"""
生成电视版内置账号密文，格式与 App 里 TvAccountCrypto 完全一致：
  {"v":1,"salt":b64,"iv":b64,"ct":b64}
  密钥 = PBKDF2-HMAC-SHA256(口令, salt, 120000 次, 32 字节)
  加密 = AES-256-GCM（12 字节 iv，密文末尾带 16 字节标签），明文 = {"name":..,"apw":..}

用法：
  pip install cryptography
  python3 make_tv_account.py            # 交互输入（口令/密码不会回显）
  python3 make_tv_account.py --verify 密文文件   # 用口令验证一个密文能否解开

输出同时写到 app/src/main/assets/tv_account.b64（和本脚本同级的 ../app/src/main/assets/）。
口令请用足够长的随机口令（它同时是服务器登录口令，APK 被拿去离线猜口令时只靠它挡住）。
口令和账号密码建议只用 ASCII 字符，避免不同系统对非 ASCII 编码不一致。
"""
import base64, getpass, json, os, sys
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC

ITER = 120000

def derive(pw: str, salt: bytes) -> bytes:
    kdf = PBKDF2HMAC(algorithm=hashes.SHA256(), length=32, salt=salt, iterations=ITER)
    return kdf.derive(pw.encode("utf-8"))

def seal(pw: str, name: str, apw: str) -> str:
    salt = os.urandom(16)
    iv = os.urandom(12)
    plain = json.dumps({"name": name, "apw": apw}, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    ct = AESGCM(derive(pw, salt)).encrypt(iv, plain, None)
    b = lambda x: base64.b64encode(x).decode("ascii")
    return json.dumps({"v": 1, "salt": b(salt), "iv": b(iv), "ct": b(ct)}, separators=(",", ":"))

def unlock(pw: str, blob: str):
    o = json.loads(blob)
    d = lambda k: base64.b64decode(o[k])
    plain = AESGCM(derive(pw, d("salt"))).decrypt(d("iv"), d("ct"), None)
    j = json.loads(plain.decode("utf-8"))
    return j["name"], j["apw"]

def main():
    if len(sys.argv) >= 3 and sys.argv[1] == "--verify":
        blob = open(sys.argv[2], encoding="utf-8").read().strip()
        pw = getpass.getpass("口令: ")
        try:
            name, _ = unlock(pw, blob)
            print("解开成功，账号名：", name)
        except Exception:
            print("解不开：口令不对或密文损坏"); sys.exit(1)
        return
    name = input("内置账号名: ").strip()
    apw = getpass.getpass("账号密码: ")
    pw = getpass.getpass("口令: ")
    pw2 = getpass.getpass("再输一次口令: ")
    if pw != pw2 or not pw or not name:
        print("口令不一致或为空"); sys.exit(1)
    blob = seal(pw, name, apw)
    assert unlock(pw, blob) == (name, apw)
    here = os.path.dirname(os.path.abspath(__file__))
    out = os.path.normpath(os.path.join(here, "..", "app", "src", "main", "assets", "tv_account.b64"))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    open(out, "w", encoding="utf-8").write(blob)
    print("已写入", out)
    print(blob)

if __name__ == "__main__":
    main()
