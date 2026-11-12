# راه‌اندازی سرور ابرک روی MikroTik CHR (RouterOS 7.23)

سرور یک ایمیج کانتینری حدوداً ۱۲ مگابایتی است. اپ‌ها از طریق HTTPS روی پورت 8443 به آن وصل می‌شوند.

> نام پارامترهای `/container` در نسخه‌های اخیر RouterOS چند بار عوض شده است.
> دستورهای زیر برای 7.20 به بعد نوشته شده‌اند. اگر روی پارامتری خطا گرفتید،
> با `?` نام درست را ببینید، مثلاً `/container/add ?`.

## ۱. فعال‌سازی کانتینر (یک بار)

```routeros
/system/package/print            # پکیج container باید نصب باشد
/system/device-mode/update container=yes
```

روی CHR باید ظرف ۵ دقیقه بعد از این دستور، ماشین مجازی را **از طرف هایپروایزر** خاموش و روشن کنید (Reset یا Power cycle). ری‌استارت از داخل RouterOS قبول نمی‌شود.

## ۲. شبکه کانتینر

```routeros
/interface/veth/add name=veth-abrak address=172.17.0.2/24 gateway=172.17.0.1
/interface/bridge/add name=containers
/ip/address/add address=172.17.0.1/24 interface=containers
/interface/bridge/port/add bridge=containers interface=veth-abrak
/ip/firewall/nat/add chain=srcnat action=masquerade src-address=172.17.0.0/24 comment=abrak-out
/ip/firewall/nat/add chain=dstnat action=dst-nat protocol=tcp dst-port=8443 \
    dst-address=<IP-ثابت-شما> to-addresses=172.17.0.2 to-ports=8443 comment=abrak-in
```

اگر فایروال chain=input یا forward را محدود کرده، اتصال TCP به پورت 8443 را به سمت 172.17.0.2 در forward اجازه دهید.

## ۳. متغیرها و فضای ذخیره

```routeros
/container/envs/add list=abrak key=ABRAK_PUBLIC_IP value=<IP-ثابت-شما>
/container/envs/add list=abrak key=ABRAK_TIMEZONE value=Asia/Tehran
# بعد از ساختن کلید آپدیت (بخش ۶):
# /container/envs/add list=abrak key=ABRAK_UPDATE_PUBKEY value=<کلید-عمومی-آپدیت>
# /container/envs/add list=abrak key=ABRAK_UPDATE_SOURCE value=https://raw.githubusercontent.com/taghvamohammad-art/abrak-config/main/updates/index.json

/container/mounts/add list=abrak-data src=/abrak-data dst=/data
```

## ۴. نصب ایمیج

1. در GitHub به **Actions → server** بروید و از آخرین اجرای موفق، artifact با نام `abrak-server-…` را دانلود کنید. داخلش فایل `abrak-server-amd64.tar` هست.
2. فایل tar را با Winbox (بخش Files) یا SFTP روی روتر آپلود کنید.

```routeros
/container/config/set tmpdir=/container-tmp
/container/add file=abrak-server-amd64.tar interface=veth-abrak root-dir=/abrak-root \
    envlists=abrak mountlists=abrak-data logging=yes start-on-boot=yes hostname=abrak
/container/print                  # صبر کنید تا status=stopped شود (یعنی استخراج تمام شده)
/container/start [find hostname=abrak]
```

## ۵. اولین اجرا

```routeros
/log/print where message~"SETUP CODE|pin"
```

در لاگ دو خط مهم می‌بینید:

- **SETUP CODE**: یک کد ۸ رقمی که فقط یک بار، موقع ثبت‌نام در اپ والد (کودک‌بان)، وارد می‌شود.
- **TLS CA pin**: یک رشته به شکل `sha256/...` که در `discovery.json` قرار می‌گیرد.

سرور در اولین اجرا یک CA خصوصی می‌سازد و در `/abrak-data/tls/ca` ذخیره می‌کند. **از این پوشه نسخه پشتیبان بگیرید.** اگر CA از دست برود، گوشی‌ها دیگر به سرور اعتماد نمی‌کنند، چون CA را پین کرده‌اند.

بررسی سلامت سرور، از یک کامپیوتر:

```
curl -k https://<IP>:8443/healthz      # باید "ok" برگرداند
```

## ۶. کلیدها و discovery.json (روی کامپیوتر خودتان)

`abrakctl` را از artifact همان workflow دانلود کنید (نسخه ویندوز: `abrakctl-windows-amd64.exe`).

```
abrakctl keygen -out keys -name discovery     # کلید کشف سرور: فقط پیش خودتان بماند
abrakctl keygen -out keys -name update        # کلید آپدیت: محتوای update.key می‌رود در GitHub Secrets

abrakctl discovery -key keys/discovery.key -server https://<IP>:8443 -pin sha256/... -out discovery.json
abrakctl verify -pub keys/discovery.pub -in discovery.json
```

فایل `discovery.json` را در ریپوی **abrak-config** کنار README قرار دهید و commit کنید.
کلیدهای **عمومی** (`discovery.pub` و `update.pub`) داخل اپ‌ها قرار می‌گیرند. آن‌ها را برای من بفرستید یا در `android/keys.properties` بگذارید.

### اگر IP سرور عوض شد

1. سرور جدید را با **همان** پوشه `/abrak-data` بالا بیاورید تا CA عوض نشود.
2. اگر IP جدید است، فایل‌های `/abrak-data/tls/server.*` را پاک کنید و `ABRAK_PUBLIC_IP` را عوض کنید. با شروع دوباره، گواهی جدیدی با همان CA ساخته می‌شود.
3. دستور `abrakctl discovery` را با آدرس جدید اجرا کنید و نتیجه را در abrak-config، commit کنید.

گوشی‌ها وقتی به سرور قدیمی وصل نشوند، فایل امضاشده جدید را می‌خوانند و به سرور جدید وصل می‌شوند.

## به‌روزرسانی سرور

ایمیج جدید را آپلود کنید، بعد:

```routeros
/container/stop [find hostname=abrak]
/container/remove [find hostname=abrak]
# دوباره دستور /container/add بخش ۴ را با فایل جدید اجرا کنید
```

داده‌ها در `/abrak-data` هستند و پاک نمی‌شوند.
