# btlink - ספריית החיבור של "גשר בלוטוס"

הקוד כאן נכתב ע"י צבי דורש ציון (Zvi-Dorsz-Zion), ברישיון MIT (`LICENSE`).

- **מקור:** https://github.com/Zvi-Dorsz-Zion/BT-Bridge, התיקייה `android/link`, קומיט `97a9bceb3dc4329f4da61701c62bbcdc240b0b36` (0.19.1, ‏28.12.2026).
- **מה שונה:** רק קובץ הבנייה (`build.gradle` במקום `build.gradle.kts`, לפי גרסת הכלים של הפרויקט). קוד ה-Java, ה-AIDL והמניפסט הועתקו בלי שינוי, ולכן יש בהם lambdas.
- **לעדכון:** מעתיקים שוב את `src/main` ומעדכנים כאן את הקומיט.

האפליקציה משתמשת רק בבקשת קבצים מהאינטרנט (`fetch`), דרך `BridgeUpdater`.
