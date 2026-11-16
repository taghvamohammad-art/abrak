# تماس صوتی: باز کردن پورت‌های رله روی میکروتیک

تماس‌ها اول سعی می‌کنند **مستقیم** بین دو گوشی وصل شوند. وقتی نشد (مثلاً بچه بیرون با اینترنت همراه است)، صدا از **رله‌ی داخل خود سرور ابرک** رد می‌شود. برنامه‌ی جدا یا کانتینر جدا لازم نیست؛ فقط باید چند پورت UDP به همان کانتینر ابرک (172.17.0.4) برسد.

## ۱. آی‌پی عمومی در تنظیمات سرور
```
/container envs print
```
باید `ABRAK_PUBLIC_IP` با مقدار `91.207.18.201` در فهرست باشد. اگر نبود:
```
/container envs add name=abrak key=ABRAK_PUBLIC_IP value=91.207.18.201
```
(اگر `name=` خطا داد، به‌جایش `list=` بنویسید.)

## ۲. باز کردن پورت‌ها
```
/ip firewall nat add chain=dstnat dst-address=91.207.18.201 protocol=udp dst-port=3478 action=dst-nat to-addresses=172.17.0.4 comment=abrak-calls
/ip firewall nat add chain=dstnat dst-address=91.207.18.201 protocol=udp dst-port=49160-49200 action=dst-nat to-addresses=172.17.0.4 comment=abrak-calls
```
اگر فایروال ورودی‌ها را می‌بندد، برای همین پورت‌ها در chain=forward اجازه بدهید.

## ۳. یک بار راه‌اندازی دوباره‌ی سرور
```
/container stop [find name=abrak-server-amd64]
/container start [find name=abrak-server-amd64]
```

## بررسی
```
/log print where message~"call relay"
```
باید خطی مثل `call relay (TURN) on udp [::]:3478, relay ports 49160-49200, public 91.207.18.201` ببینید.

رله فقط به کسانی سرویس می‌دهد که از سرور ابرک رمز موقت گرفته‌اند (رمزها ۱۲ ساعته‌اند) و به آی‌پی‌های داخلی خانه (192.168.x و…) هیچ بسته‌ای نمی‌فرستد.
