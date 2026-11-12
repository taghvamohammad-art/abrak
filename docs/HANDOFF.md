# تحویل پروژه: کودک‌بان و ابرک

این سند وضعیت پروژه را برای هر کسی که کار را ادامه می‌دهد توضیح می‌دهد.

## پروژه

یک سامانه کنترل والدین برای اندروید، برای استفاده‌ی شخصی و با امکان تجاری‌سازی در آینده:

| بخش | پکیج / مسیر | وضعیت |
|---|---|---|
| سرور | `server/` (Go 1.24، فقط کتابخانه استاندارد) | کامل، تست‌شده، CI سبز |
| ابزار کلید و امضا | `server/cmd/abrakctl` | کامل |
| ماژول مشترک اندروید | `android/core` (`ir.abrak.core`) | کامل، تست واحد دارد |
| رابط مشترک (Compose) | `android/ui` (`ir.abrak.ui`) | کامل |
| ابرک، اپ کودک | `android/kid` (`ir.abrak.kid`) | کامپایل و تست‌شده؛ روی گوشی واقعی امتحان نشده |
| کودک‌بان، اپ والد | `android/parent` (`ir.abrak.parent`) | کامپایل و تست واحد در CI؛ روی گوشی واقعی و با سرور واقعی امتحان نشده |
| ساخت خودکار پچ تفاضلی در CI | `.github/workflows/` | ساخته نشده |

## اسناد مرجع (اول این‌ها را بخوانید)

- `docs/PROTOCOL.md`: همه‌ی endpointها، بدنه‌ها، مدل Policy، فرمت فایل‌های امضاشده، و قواعد آپدیت تفاضلی
- `docs/DEPLOY_CHR.md`: راه‌اندازی سرور روی MikroTik CHR (RouterOS 7.23)
- `README.md`: معرفی و ساختار ریپو

## تصمیم‌های قطعی (تغییر ندهید)

- **زبان و جهت:** همه‌ی UI فارسی و راست‌به‌چپ است. ارقام فارسی‌اند (`ir.abrak.core.Fa`)، تاریخ‌ها شمسی (`Fa.dateTitle` و `Fa.toJalali`)، و فونت Vazirmatn است که CI با `android/scripts/fetch-fonts.sh` دانلود می‌کند.
- **ظاهر:** پالت رنگ و کامپوننت‌ها در `android/ui` هستند: `AbrakTheme(AbrakLook.PARENT)`، `TimeRing`، `UsageBar`، `Chip`، `CardBox`. یک ماکاپ تأییدشده هم وجود دارد که صاحب پروژه تصویرش را جدا می‌دهد.
- **ارتباط:**
  - HTTPS فقط با CA خصوصی پین‌شده (`Http.pinned`).
  - آدرس سرور از `discovery.json` امضاشده (Ed25519) پیدا می‌شود. کلاس آن `Discovery` است.
  - توکن Bearer است.
  - رویدادهای لحظه‌ای با SSE می‌آیند. هیچ وابستگی به Firebase یا سرویس‌های گوگل نیست (به خاطر شرایط ایران).
- **کلاینت API والد آماده است:** کلاس `ir.abrak.core.ParentApi` در `android/core/src/main/java/ir/abrak/core/Api.kt` همه‌ی فراخوانی‌ها را دارد: ثبت‌نام با کد راه‌اندازی، خانواده، فرزند، قوانین، کم و زیاد کردن زمان، قفل، اینترنت، کد اتصال، درخواست‌ها، هشدارها و رویدادها. مدل‌ها در `Models.kt` هستند.
- **آپدیت:** کلاس `ir.abrak.core.Updater` آپدیت تفاضلی (BSDIFF40) با fallback به APK کامل را پیاده‌سازی کرده است.
- **امضا:** keystore در GitHub Secrets است (`ABRAK_KEYSTORE_B64` و سه Secret دیگر). APKهای release با آن امضا می‌شوند. فایل keystore هرگز نباید وارد ریپو شود.
- **نسخه:** `versionCode` برابر شماره‌ی اجرای CI است (`ABRAK_VERSION_CODE`).

## بیلد

- سرور:

  ```
  cd server && go test ./...
  ```

- اندروید: AGP 8.7.3، Kotlin 2.1.0، compileSdk 35، minSdk 26، JDK 17، Gradle 8.14.3. در CI بیلد با `gradle` اجرا می‌شود (gradle wrapper در ریپو نیست).

  ```
  cd android && ./scripts/fetch-fonts.sh && gradle :kid:assembleRelease
  ```

- **CI:**
  - `.github/workflows/server.yml`: تست سرور، `abrakctl` برای لینوکس و ویندوز، و ایمیج کانتینر `abrak-server-amd64.tar`
  - `.github/workflows/android.yml`: تست‌های واحد و APKها
  - هر دو الان سبز هستند.
- ماژول `parent` فقط وقتی در بیلد وارد می‌شود که `android/parent/build.gradle.kts` وجود داشته باشد (`settings.gradle.kts`). workflow اندروید هم در آن صورت `:parent:assembleRelease` را خودکار می‌سازد.

## کارهای باقی‌مانده

1. **اپ والد (`android/parent`):** ساخته شد. چهار زبانه مطابق ماکاپ دارد (خانه، گزارش، قوانین، تنظیمات) به‌علاوه‌ی صفحه‌ی هر فرزند، قوانین اپ‌ها و هشدارها. اعلان پس‌زمینه با WorkManager است (`Notify.kt`، هر ۱۵ دقیقه) و به‌روزرسانی زنده با SSE وقتی اپ باز است. مانده:
   - تست با سرور واقعی و گوشی واقعی.
   - کاشی «موقعیت» ماکاپ ساخته نشده، چون پروتکل endpoint موقعیت ندارد.
   - «بازی‌ها (۶ اپ)» و «فقط بعد از ۱۶:۰۰» در ماکاپ (گروه اپ و زمان‌بندی برای هر اپ) در مدل `Rules` وجود ندارد؛ قوانین اپ تک‌به‌تک است.
   - اگر والد گوشی‌اش را عوض کند راهی برای ورود دوباره نیست (کد راه‌اندازی یک‌بارمصرف است)؛ سرور باید endpoint افزودن والد یا ورود مجدد بگیرد.
2. **پچ تفاضلی در CI:** بعد از بیلد، APKهای چند نسخه‌ی قبلی از Releases ریپوی عمومی `abrak-config` دانلود شوند. پچ‌ها با `bsdiff` ساخته شوند. فهرست امضاشده با `abrakctl release -key env:ABRAK_UPDATE_KEY ...` ساخته شود. فایل‌ها به Releases و `updates/index.json` در `abrak-config` منتشر شوند. این کار یک PAT برای push به `abrak-config` لازم دارد (Secret: `CONFIG_REPO_TOKEN`).
3. **حالت سبک ابرک:** برای گوشی‌های بدون Device Owner، با Accessibility و صفحه‌ی قفل و رضایت VPN.
4. **تست روی گوشی واقعی:** سامسونگ و شیائومی، در هر دو حالت.

## پیش‌نیازهای اجرایی که صاحب پروژه انجام می‌دهد

- بالا آوردن سرور روی CHR (`docs/DEPLOY_CHR.md`) و برداشتن کد راه‌اندازی و پین CA از لاگ
- ساختن کلیدهای discovery و update با `abrakctl keygen`، و قرار دادن `discovery.json` امضاشده در `abrak-config`
- ~~کلیدهای عمومی~~ انجام شد: کلیدهای عمومی discovery و update به‌عنوان پیش‌فرض در `android/core/build.gradle.kts` هستند (Variable هم‌نام در گیت‌هاب، اگر ساخته شود، اولویت دارد). کلید عمومی update باید در Container سرور هم به‌عنوان `ABRAK_UPDATE_PUBKEY` تنظیم شود.

## ریپوها

- `taghvamohammad-art/abrak` (Private): کد
- `taghvamohammad-art/abrak-config` (Public): فقط فایل‌های امضاشده و Releases
