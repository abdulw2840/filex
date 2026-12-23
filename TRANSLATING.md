# Translating filex

filex is getting ready for other languages. Its text is moving into Android's string resources, and the welcome tour, tips, update reminders, backup and About screens are already there. The rest of the app follows step by step; anything not yet moved stays in English.

## Adding a language

1. Copy `app/src/main/res/values/strings.xml` to `app/src/main/res/values-<code>/strings.xml`, for example `values-de` for German or `values-pt-rBR` for Brazilian Portuguese.
2. Translate the text between the tags. Keep the names and the placeholders exactly as they are: `%1$s`, `%2$d` and so on stand for a version, a number or a date.
3. Keep `\'` before apostrophes, as in the English file.
4. Leave out anything marked `translatable="false"`.
5. Open a pull request. Unfinished files are fine: missing lines simply show in English.
