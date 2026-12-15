# Gemini prompt workflow

The prompt templates are composed in src/App.jsx from the project settings. Each stage prompt is standalone. The Master Task asks Gemini to create a ZIP with all deliverables when supported, but explicitly requires honest reporting of unavailable audio, image, or synchronized subtitle generation.

Use Gemini Task when the user's account has access. Otherwise use ordinary Gemini chat. No API integration or app automation is implied.
