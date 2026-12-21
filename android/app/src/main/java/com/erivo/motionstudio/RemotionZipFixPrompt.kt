package com.erivo.motionstudio

object RemotionZipFixPrompt {
    val text = """তুমি একজন Senior Remotion Developer এবং Node.js Build Engineer। আমার আপলোড করা ZIP ফাইলটি সম্পূর্ণ পরীক্ষা করে Render Failure সমস্যাটি ঠিক করে একটি নতুন, সম্পূর্ণ কাজের ZIP তৈরি করে দাও।

বর্তমান সমস্যার সুনির্দিষ্ট Error:
package.json must include Remotion CLI, bundler, and renderer dependencies. Missing: @remotion/renderer

আমার ZIP আপলোড করার পর GitHub Actions-এর Prepare Worker এই Error দেখাচ্ছে। ফলে পাঁচটি Render Worker চালুই হচ্ছে না।

১. ZIP সম্পূর্ণ পরীক্ষা করো
- ZIP Extract করে সম্পূর্ণ Project Structure পরীক্ষা করো।
- package.json এবং lock file থাকলে সেটিও পরীক্ষা করো।
- Remotion-এর প্রয়োজনীয় dependencies ঠিক আছে কি না যাচাই করো।
- Project-এর Entry Point, Composition ID এবং Render Configuration পরীক্ষা করো।

২. Remotion Dependencies ঠিক করো
package.json-এর dependencies-এ প্রয়োজন অনুযায়ী নিচের চারটি dependency অবশ্যই রাখবে:
- remotion
- @remotion/cli
- @remotion/bundler
- @remotion/renderer

সব Remotion package-এর version অবশ্যই একই হতে হবে। Project-এ আগে থেকে ব্যবহৃত compatible Remotion version অনুসরণ করবে। নিজের ইচ্ছামতো অন্য version বসিয়ে compatibility নষ্ট করবে না।

Dependencies-এর প্রয়োজনীয় configuration ঠিক করো। Lock file থাকলে সেটিও package.json-এর সঙ্গে সামঞ্জস্যপূর্ণ করো।

৩. Build Configuration পরীক্ষা করো
- Remotion Entry Point সঠিক করো।
- Composition ID সঠিক রাখো।
- প্রয়োজনীয় scripts এবং configuration ঠিক করো।
- কোনো missing dependency বা broken import থাকলে ঠিক করো।
- Public assets এবং image paths যেন নষ্ট না হয়।
- আগে থাকা ভিডিওর design, animation, transitions, subtitles, audio এবং visual elements অপরিবর্তিত রাখো।

৪. GitHub Actions Compatibility
এই ZIP অবশ্যই আমার GitHub Actions-এর পাঁচটি Parallel Render Worker-এর সঙ্গে compatible হতে হবে।
- Worker যেন ZIP Extract করার পর dependencies install করতে পারে।
- Remotion CLI, Bundler এবং Renderer পাওয়া যায় এমনভাবে configuration করো।
- পাঁচটি Worker-এর Render Output Combine করার উপযোগী রাখো।
- MP4 Export এবং Final Render Publication-এর জন্য প্রয়োজনীয় configuration ঠিক রাখো।

৫. Environment Limitation
আমার বর্তমান পরিবেশে npm install এবং npx remotion bundle চালানোর সুযোগ নেই।
তাই আমাকে এই command চালাতে বলবে না। ZIP-এর source files, package.json, dependency configuration এবং project structure পরীক্ষা করে যতটুকু সম্ভব সরাসরি ঠিক করো।

যদি তোমার নিজস্ব execution environment-এ build বা validation করার সুযোগ থাকে, সেখানে পরীক্ষা করবে। পরীক্ষা না করে সফল Build হয়েছে বলে দাবি করবে না।

গুরুত্বপূর্ণ শর্ত
- মূল Project-এর কোনো design বা functionality পরিবর্তন করবে না।
- অপ্রয়োজনীয় ফাইল Delete করবে না।
- পাঁচটি Render Worker-এর architecture পরিবর্তন করবে না।
- শুধু প্রয়োজনীয় ফাইলগুলো সংশোধন করবে।
- কোনো placeholder বা অসম্পূর্ণ configuration রেখে দেবে না।

Final Deliverable
সব কাজ শেষে আমাকে একটি নতুন ZIP দেবে।
ZIP-এর নাম হবে: next-cut-remotion-fixed.zip

সঙ্গে সংক্ষেপে জানাবে:
1. কী কারণে Render Failure হচ্ছিল।
2. কোন কোন ফাইল পরিবর্তন করেছ।
3. Remotion Dependencies ঠিক হয়েছে কি না।
4. পাঁচটি Worker-এর সঙ্গে Compatibility যাচাই করা হয়েছে কি না।
5. কোন কোন Validation বাস্তবে চালিয়ে সফল হয়েছ এবং কোনগুলো চালানো সম্ভব হয়নি।

শুধু পরামর্শ দিয়ে কাজ শেষ করবে না। আপলোড করা ZIP সরাসরি সংশোধন করে নতুন ZIP তৈরি করে দেবে।"""
}
