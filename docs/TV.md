# نصب ابرک روی تلویزیون (Android TV / Google TV)

همان برنامه‌ی «ابرک» گوشی روی تلویزیون هم نصب می‌شود و خودش صفحه‌های مخصوص تلویزیون را نشان می‌دهد.
روی تلویزیون، وقتی زمان تمام شود، قفل باشد یا وقت خواب باشد، **کل تلویزیون** (اپ‌ها، شبکه‌های آنتنی و ورودی HDMI) پشت صفحه‌ی ابرک می‌ماند.

نیاز: یک کامپیوتر با `adb` (همان `C:\platform-tools\adb.exe`) و فایل APK ابرک، روی همان شبکه‌ی تلویزیون.

## ۱. در کودک‌بان
صفحه‌ی خانه ← «+ تلویزیون» ← نام و وقت روزانه ← «افزودن».

## ۲. روشن کردن اشکال‌زدایی روی تلویزیون
1. Settings ← Device Preferences ← About ← روی **Android TV OS build** هفت بار OK بزنید.
2. Settings ← Device Preferences ← Developer options ← **USB debugging** را روشن کنید.
3. آی‌پی تلویزیون: Settings ← Network & Internet ← شبکه‌ی وصل.

```
adb connect IP-تلویزیون:5555
```
روی تلویزیون «Allow USB debugging?» می‌آید: «Always allow» را تیک بزنید و OK.

اگر وصل نشد: در Developer options گزینه‌ی **Wireless debugging** را روشن کنید ← «Pair device with pairing code» و بعد:
```
adb pair IP:پورت-جفت‌سازی کد
adb connect IP:پورت-اصلی
```

## ۳. حذف موقت حساب‌ها (بدون ریست)
Settings ← Accounts & sign-in ← حساب گوگل ← **Remove**. اگر حساب Sony یا حساب دیگری هست، آن را هم.
برنامه‌ها پاک نمی‌شوند. بررسی:
```
adb shell dumpsys account | findstr /C:"Accounts:"
```
باید `Accounts: 0` باشد.

## ۴. نصب و فعال کردن حالت کامل
به همین ترتیب (دستور dpm آخر است، چون بلافاصله adb را برای امنیت می‌بندد):
```
adb install -r abrak-kid.apk
adb shell appops set ir.abrak.kid GET_USAGE_STATS allow
adb shell dumpsys deviceidle whitelist +ir.abrak.kid
adb shell dpm set-device-owner ir.abrak.kid/.admin.AbrakAdminReceiver
```
خط آخر باید `Success` بدهد. بعد ابرک را از ردیف برنامه‌های تلویزیون باز کنید.

اگر خطای «already some accounts» یا «not allowed» داد و حسابی هم نمانده (حساب مخفی سازنده)، **حالت ساده**:
```
adb shell dpm set-active-admin ir.abrak.kid/.admin.AbrakAdminReceiver
```
و بقیه‌ی دستورها مثل بالا. در حالت ساده سقف و قفل کار می‌کند، ولی کسی که در تنظیمات بگردد می‌تواند ابرک را متوقف کند (در کودک‌بان هشدار می‌گیرید).

## ۵. اتصال
در کودک‌بان، صفحه‌ی تلویزیون ← «گرفتن کد اتصال». روی تلویزیون کد ۶ رقمی و رمز والدین را وارد کنید.

## ۶. برگرداندن حساب گوگل
Settings ← Accounts & sign-in ← Add account.

## بعد از نصب
- adb برای امنیت خاموش می‌شود. برای کار دوباره: روی تلویزیون در ابرک «حالت والدین» ← رمز ← «گزینه‌های توسعه‌دهنده (ADB)».
- به‌روزرسانی ابرک تلویزیون، مثل گوشی، از کودک‌بان (تنظیمات ← «ابرک روی گوشی‌ها و تلویزیون») یا خودکار انجام می‌شود.
