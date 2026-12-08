# Contributing to FontLens

Thanks for your interest! FontLens is a personal project that I share for anyone who finds it useful. There are many ways to help, and you don't need to write code to make a real difference.

## 1. Test the app on your phone
I can only test FontLens on **Android 13 and 14**. If you have a different Android version (the app supports Android 8.0 and above), a different brand or a different screen size, you can help just by using the app and telling me what happens. Please include:
- your Android version and phone model
- what you did and what you expected
- a screenshot if something looks wrong

Testing with unusual fonts (big CJK fonts, variable fonts, broken or odd files, fonts for rare scripts) is especially valuable.

## 2. Open an issue
Please [open an issue](../../issues) for any of these:
- **Bugs and broken features:** crashes, wrong behavior, layout problems
- **Missing languages or scripts:** a language the app doesn't detect or list
- **Wrong sample text:** a sample text that is incorrect, unnatural, or missing for a language
- **Improvement suggestions:** things that could be clearer or easier to use
- **Feature requests:** ideas for new features

Before opening one, please check whether a similar issue already exists. One problem per issue makes them easier to follow.

## 3. Open a pull request
If you have a fix or an improvement, pull requests are welcome.
- For anything big, please open an issue first so we can agree on the approach.
- Keep each pull request focused on one thing.
- Make sure the build, unit tests and lint pass (the GitHub Actions workflow runs them).
- By contributing, you agree that your work is released under the project's [GPL license](LICENSE).

## 4. Share your font knowledge
I don't know much about fonts internals, so if you are a **font specialist** or typeface designer, your knowledge would help a lot. The areas where I most need advice:
- **Glyph mapping:** how characters map to glyphs, and what the glyph map should show
- **Empty and whitespace glyph recognition:** telling empty, whitespace and invisible glyphs apart correctly (zero-width characters, combining marks, and so on)
- Script and language coverage rules, OpenType features, and variable font handling

You can share what you know in an issue, or send a pull request with the fix. Pointers to specifications or fonts that reproduce a problem are very welcome.

## 5. Donate
I have spent many hours on this project. If you find it useful and want to support it, a donation is appreciated, but never expected. The app will stay free and open source either way.

If you have a **feature you need**, you can also support the project with a donation and ask for it. Please contact me first so we can agree on what is possible. Donations don't guarantee a feature, and each request is something we agree on together.