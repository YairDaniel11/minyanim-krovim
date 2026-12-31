# מניינים קרובים

אפליקציית Android (Java, minSdk 19 - תומכת גם במכשירי מקשים ישנים) שמציגה אילו מניינים מתחילים עכשיו, איזה מניין התחיל לאחרונה, ורשימה שבועית מלאה. נתוני ברירת המחדל ארציים (נדרים פלוס, מוטמעים בבנייה + הורדה מ-GitHub), ואפשר גם קובץ JSON אישי. כוללת זמני היום (חישוב אסטרונומי), התראות, ווידג'ט, שני מיקומים שמורים וערכות נושא.

## מבנה
- `app/src/main/java/com/meir/minyanimkrovim/` - הקוד:
  - `MainActivity` - מסך ראשי: כרטיסיות מיקום (בית/עבודה), שורת ימים, צ'יפי סינון תפילה (קרובה/הכל/שחרית/מנחה/ערבית), מניין קרוב/אחרון, רשימה עם פס צד ותג זמן, גיליון תחתון (פרטים + תזכורת), באנר עדכון. חתימת תוכן ב-`populateList` מונעת בנייה מחדש ו"קפיצת גלילה".
  - `MinyanDataStore`, `MinyanEntry` - טעינה ופענוח (ארצי/קובץ/שניהם); `importNationalFromUri` - ייבוא עדכון נתונים ארצי מהמחשב.
  - `AreaPrefs` - אזור פעיל + שני חריצי מיקום שמורים (`setProfile`/`setActiveProfile`; הפעיל מועתק לאזור הרגיל, כך שכל שאר הקוד קורא ממנו); `AreaActivity`, `LocationsActivity` (מסך מיקומים שמורים: כתובת/שכונה/בית כנסת/GPS, שם חופשי), `DefaultCities`, `LocationPrefs`.
  - `AddressGeocoder` - חיפוש כתובת, בסדר: (א) `AddressDb` - מאגר רחובות ומספרי בית ארצי מ-OpenStreetMap (ODbL), ב-`app/src/main/assets/addrdb/*.gz` (~1.8MB, נבנה ע"י `tools/build_address_db.py`, פורמט ב-`tools/addrdb_common.py`; קורא טהור בלי Context, בדיקות עם fixture ב-`src/test/resources/addrdb`); (ב) אם לא נמצא או נמצא רק מרכז רחוב למספר שהוקלד - `AddressMatcher` (כתובות בתי הכנסת בנתונים); (ג) חיפוש באינטרנט (Nominatim) רק בלחיצת המשתמש. נרמול השמות ב-`AddressDb` חייב להישאר זהה ל-`addrdb_common.py`.
  - `WalkGraph` + `WalkRouter` + `WalkInstructions` + `WalkGraphStore` - הוראות הליכה אופליין לכל הארץ (אריחים `il_<שורה>_<עמודה>.wg` שנבנים ע"י `tools/build_walk_country.py`, בתוספת גרפים מפורטים לערים חרדיות: בני ברק, ירושלים, בית שמש, מודיעין עילית, ביתר עילית, אלעד, אשדוד, פתח תקווה; בניית אזור בודד: `--region X --bbox S,W,N,E`): גרף OSM מוטמע ב-`assets/walkgraph/<region>.wg` (נבנה ע"י `tools/build_walk_graph.py`, פורמט ב-`tools/walkgraph_common.py` שכולל גם A* והוראות ייחוס בפייתון - `tools/test_walk_graph.py`; קובץ לכל אזור, כך שמוסיפים אזורים בלי קוד; `WalkGraphStore` קורא רק כותרות בהפעלה, טוען גרף לפי צורך ובוחר את הגרף הקטן ביותר שמכסה את שתי הנקודות). ליבה טהורה בלי Context (בדיקות: `WalkRoutingTest` + fixture ב-`src/test/resources/walkgraph`). משולב ב-`DirectionActivity` (כפתור "הצג הוראות הליכה"; אופליין קודם, אחרת OSRM). כללי הניסוח/ספים ב-Java וב-Python חייבים להישאר זהים.
  - `AppClock` - מקור הזמן היחיד (שעון מכשיר או ידני עם היסט). **להשתמש ב-`AppClock.now()/nowMillis()` ולא ב-`Calendar.getInstance()`/`System.currentTimeMillis()`**; לאזעקות `AppClock.toRealMillis()`.
  - `SunTimes`, `ZmanimActivity`, `ZmanimList`, `ZmanAlarmStore` - זמני היום והתראות להם.
  - `AlarmScheduler`, `AlarmReceiver`, `BootReceiver` (גם MY_PACKAGE_REPLACED/TIME_SET/TIMEZONE_CHANGED) - התראות, תזכורות חד-פעמיות ושרידות אתחול/עדכון.
  - `BaseWidgetProvider` + `MinyanWidgetProvider` (משולב), `MinyanOnlyWidgetProvider`, `ZmanOnlyWidgetProvider` - ווידג'טים (רענון משותף כל ~5 דקות ב-AlarmManager פנימי). `MinyanDataStore` שומר cache בזיכרון (נפסל ב-`invalidateCache()` ובשינוי קובץ/אזור/רדיוס/הסתרה).
  - `UpdateChecker` - בדיקת גרסה חדשה מול GitHub Releases (פעם ב-24 שעות).
  - `ApkUpdater` - עדכון מתוך האפליקציה (כמו בעוזר אישי): כפתור "עדכון" בבאנר מוריד את ה-APK מהשחרור (רק מ-releases/download של המאגר), עם אחוזים וביטול, ופותח את מסך ההתקנה (אנדרואיד 8+: אישור חד-פעמי להתקנה; 7+: דרך `ApkUpdater$ApkProvider`). הקבצים נמחקים ב-MY_PACKAGE_REPLACED. בלי קובץ בשחרור - עמוד השחרור בדפדפן.
  - `MinyanQueryProvider` - ממשק קריאה בלבד (exported, `content://com.meir.minyanimkrovim.query/`) לאפליקציה "עוזר אישי" (מאגר שכן): `profiles` (slot, label, active - בלי כתובות) ו-`next?profile=&prayer=&count=` (המניינים הבאים מ-`AppClock`, סביב מיקום שמור דרך `MinyanDataStore.loadAllAt` בלי לשנות את הפעיל; אם היום נגמר - מחר). `ShortcutIntents.EXTRA_PROFILE` עם `ACTION_NEXT_MINYAN` פותח את המסך במיקום הזה. שינוי בעמודות - לעדכן גם את `Minyanim.java` שם.
  - `ThemeUtil`, `BaseActivity`, `Dialogs`, `ChipFlowLayout` - ערכות נושא (טורקיז, נייבי, זהב, גרפיט, ספיה-בהיר בלבד, AMOLED-כהה בלבד; הוספת ערכה מתועדת בכותרת `ThemeUtil`), דיאלוגים, שורת צ'יפים עוטפת.
  - `FileBrowserActivity` - דפדפן קבצים פנימי למכשירים ישנים; `SettingsActivity`, `DataDownloader`, `ShulListActivity`.
- `data/minyanim-israel.json` - הנתונים הארציים; `tools/update_minyanim.py` + `.github/workflows/weekly-data.yml` - עדכון שבועי.
- **עדכוני משתמשים:** `data/community.json` (נבנה ע"י `tools/merge_reports.py` ב-`community-data.yml`, בדיקות `tools/test_merge_reports.py`) מונח מעל הנתונים הארציים ב-`CommunityData.apply` מתוך `MinyanDataStore.readNationalRoot` - כך כל המסכים, הווידג'ט וה-`MinyanQueryProvider` מקבלים אותו. דיווח: `ReportActivity` + `ReportSender` (תור כשאין רשת), והאתר `report.html` (ES5 בלבד). הקליטה: טופס Google וגיליון של בעל המאגר (השדות `form`, `entry`, `sheet` ב-community.json; כל תשובה = תקציר ואחריו JSON). לכל תפילה נשמרת ב-`u` רשימת השעות שמשתמשים הוסיפו או שינו (באפליקציה `cut`), ורק הן מסומנות "עודכן ע"י המשתמשים". בדיווח יש בחירות מוכנות: נץ החמה, 20 דק' לפני/אחרי השקיעה. שינוי בפורמט או בכללי הבדיקה - לעדכן ב-merge_reports.py, באתר ובאפליקציה יחד.
- **עדכון דרך "גשר בלוטוס"** (לטלפון בלי אינטרנט; אפליקציה נפרדת `com.btbridge.app`, אנדרואיד 4.4+ מגרסה 0.21): `BridgeUpdater` + כפתור ב-`AreaActivity` שמוצג רק כשהגשר מותקן. הספרייה שלו ב-`btlink/` (MIT, העתק מדויק בלי שינוי - ראו `btlink/README.md`; ה-AIDL חייב להישאר זהה למקור). המחשב מוריד את אותם קבצים כמו `DataDownloader`, והם נבדקים ונשמרים ב-`MinyanDataStore.saveDownloadedNational` וב-`CommunityData.save`.
- `Tls` - חיבור מאובטח לאנדרואיד 4.4 עד 7 (צפני GCM ותעודות שורש, `src/main/resources/.../roots.pem`); לקרוא `Tls.prepare(conn)` בכל חיבור ל-GitHub ול-Google.
- `README.md` - תיאור, נתונים ארציים, וכל פורמט ה-JSON האישי.
- `.github/workflows/build.yml`, `.gitlab-ci.yml`, `gradlew` + `gradle/wrapper`.

## בנייה והרצה
- AGP 8.5.2, compileSdk/targetSdk 34, minSdk 19, Java 8 (בלי lambdas בקוד הקיים - מחלקות אנונימיות), applicationId `com.meir.minyanimkrovim`.
- **המדיניות: אין להוריד SDK/כלים או לבנות מקומית ללא אישור; הבנייה נעשית ב-GitHub Actions.** לכן קוד חדש לא קומפל מקומית - לאמת בבנייה ובמכשיר.

## שחרור / CI
- `build.yml` (push ל-main + dispatch + weekly-data): בונה APK חתום (release) מסודות GitHub, `versionName` = `1.<run_number>`, ומפרסם GitHub Release (שם הקובץ `minyanim-krovim-<versionName>-<variant>.apk`). כל push ל-main מפרסם גרסה חדשה.
- `.gitlab-ci.yml`: בנייה דומה ב-GitLab.

## מוסכמות ומלכודות
- הרשאות: WAKE_LOCK, RECEIVE_BOOT_COMPLETED, POST_NOTIFICATIONS, SCHEDULE_EXACT_ALARM, USE_EXACT_ALARM, READ_EXTERNAL_STORAGE, INTERNET, ACCESS_COARSE/FINE_LOCATION (GPS אופציונלי).
- Android 10+ בורר קבצים של המערכת; ישנים - דפדפן פנימי.
- זמני שקיעה/נץ - חישוב אסטרונומי כללי (דיוק 1-2 דקות), לא פסיקה הלכתית.
- המסך כולו נגלל כיחידה אחת לטובת מכשירי מקשים; ניווט DPAD ופוקוס גלוי חשובים בכל מסך חדש.
- ווידג'ט (RemoteViews) לא יכול להשתמש ב-`?attr` של הערכה.
- הערות ותיעוד בעברית.
