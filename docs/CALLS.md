# تماس صوتی: راه‌اندازی رله (TURN) روی میکروتیک

تماس‌ها اول سعی می‌کنند **مستقیم** بین دو گوشی وصل شوند. وقتی نشد (مثلاً بچه بیرون با اینترنت همراه است)، صدا از یک **رله** روی میکروتیک خودتان رد می‌شود. این رله برنامه‌ی آزاد coturn است که در یک کانتینر جدا کنار سرور ابرک اجرا می‌شود.

بدون رله هم تماس کار می‌کند، ولی فقط وقتی دو گوشی بتوانند مستقیم به هم برسند (معمولاً روی وای‌فای).

## ۱. یک رمز بسازید
روی کامپیوتر در PowerShell:
```
-join ((48..57)+(97..122) | Get-Random -Count 32 | % {[char]$_})
```
خروجی (۳۲ حرف و عدد) را جایی نگه دارید؛ پایین به‌جای `RAMZ` می‌گذارید.

## ۲. کانتینر رله
در ترمینال میکروتیک:
```
/interface veth add name=veth-turn address=172.17.0.5/24 gateway=172.17.0.1
/interface bridge port add bridge=br-containers interface=veth-turn
/container add remote-image=coturn/coturn:latest interface=veth-turn root-dir=/turn-root logging=yes start-on-boot=yes cmd="-n --log-file=stdout --listening-port=3478 --min-port=49160 --max-port=49200 --use-auth-secret --static-auth-secret=RAMZ --realm=abrak --external-ip=91.207.18.201/172.17.0.5 --fingerprint --no-cli --no-tls --no-dtls --denied-peer-ip=10.0.0.0-10.255.255.255 --denied-peer-ip=172.16.0.0-172.31.255.255 --denied-peer-ip=192.168.0.0-192.168.255.255"
```
چند دقیقه صبر کنید تا دانلود شود (`/container print` وضعیت را نشان می‌دهد)، بعد:
```
/container start [find interface=veth-turn]
```

## ۳. باز کردن پورت‌ها
```
/ip firewall nat add chain=dstnat dst-address=91.207.18.201 protocol=udp dst-port=3478 action=dst-nat to-addresses=172.17.0.5 comment=abrak-turn
/ip firewall nat add chain=dstnat dst-address=91.207.18.201 protocol=tcp dst-port=3478 action=dst-nat to-addresses=172.17.0.5 comment=abrak-turn
/ip firewall nat add chain=dstnat dst-address=91.207.18.201 protocol=udp dst-port=49160-49200 action=dst-nat to-addresses=172.17.0.5 comment=abrak-turn
```
اگر فایروال ورودی‌ها را می‌بندد، برای همین پورت‌ها در chain=forward اجازه بدهید.

## ۴. معرفی رله به سرور ابرک
```
/container envs add name=abrak key=ABRAK_TURN_SECRET value="RAMZ"
/container envs add name=abrak key=ABRAK_TURN_URLS value="stun:91.207.18.201:3478,turn:91.207.18.201:3478?transport=udp,turn:91.207.18.201:3478?transport=tcp"
/container stop [find name=abrak-server-amd64]
/container start [find name=abrak-server-amd64]
```
(اگر `name=` خطا داد، به‌جایش `list=` بنویسید.)

## بررسی
```
/log print where topics~"container" and message~"turn"
```
باید خطی مثل `listener opened on : 172.17.0.5:3478` ببینید.
