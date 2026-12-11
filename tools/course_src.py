# -*- coding: utf-8 -*-
"""Taipei Talk course content (Taiwan Mandarin, speaking + listening).

Token spec: words separated by spaces, each word is CHARS:pin-yin (syllables joined by '-').
A word without ':' is punctuation. Pinyin uses Taiwan readings (e.g. xīngqí, shúshu,
péngyǒu, rènshì) and marks the tone changes of 一 and 不 the way textbooks do.
Edit this file, then run: python3 tools/build_course.py
"""

UNITS = []
ITEMS = []
ROLEPLAYS = []


def I(id, spec, en, pic="", pq=True, note=None, reply_to=None, accept=None, lit=None):
    ITEMS.append(dict(id=id, spec=spec, en=en, pic=pic, pq=pq, note=note,
                      reply_to=reply_to, accept=accept or [], lit=lit))
    return id


def L(id, title, items, tip=None):
    return dict(id=id, title=title, items=items, tip=tip)


def U(id, title, subtitle, track, scene, color, lessons, roleplays=()):
    UNITS.append(dict(id=id, title=title, subtitle=subtitle, track=track, scene=scene,
                      color=color, lessons=lessons, roleplays=list(roleplays)))


# ---------------------------------------------------------------- Unit 1
U("u1", "First words", "Hello, thanks, sorry", "basics", "greet", "#E4572E", [
    L("u1l1", "Hello & thank you", [
        I("nihao", "你好:nǐ-hǎo", "hello", "👋",
          note="Written nǐ hǎo but said ní hǎo: when two 3rd tones meet, the first one rises."),
        I("xiexie", "謝謝:xiè-xie", "thank you", "🙏"),
        I("bukeqi", "不客氣:bú-kè-qì", "you're welcome", "😊", note="Taiwan says kèqì with a full second tone."),
        I("zaijian", "再見:zài-jiàn", "goodbye", "🚶"),
        I("zaoan", "早安:zǎo-ān", "good morning", "🌅"),
        I("wanan", "晚安:wǎn-ān", "good night", "🌙"),
        I("baibai", "掰掰:bāi-bāi", "bye-bye (casual)", "👋", pq=False, note="Very common in Taiwan, even with older people."),
    ], tip="Tones change meaning in Mandarin. Listen first, copy the melody, and don't worry about reading."),
    L("u1l2", "Sorry & excuse me", [
        I("duibuqi", "對不起:duì-bù-qǐ", "I'm sorry", "🙇", note="For real apologies. For small things, use 不好意思."),
        I("meiguanxi", "沒關係:méi-guān-xì", "it's okay / never mind", "👌"),
        I("buhaoyisi", "不好意思:bù-hǎo-yì-si", "excuse me / sorry (small things)", "😅",
          note="The most useful phrase in Taiwan: to get attention, squeeze past, or say a light sorry."),
        I("qingwen", "請問:qǐng-wèn", "excuse me, may I ask…", "❓", note="Start a question to a stranger with this."),
        I("meiwenti", "沒問題:méi-wèn-tí", "no problem", "🆗"),
    ]),
    L("u1l3", "Yes & no", [
        I("shi", "是:shì", "yes / to be", "✅"),
        I("bushi", "不是:bú-shì", "no / it isn't", "❌"),
        I("hao", "好:hǎo", "good / okay", "👍"),
        I("dui", "對:duì", "right / correct", "✔️"),
        I("yao", "要:yào", "want / yes, please", "🙋"),
        I("buyao", "不要:bú-yào", "don't want / no, thanks", "🙅"),
        I("you", "有:yǒu", "have / there is", "📦", pq=False),
        I("meiyou", "沒有:méi-yǒu", "don't have / there isn't", "🚫"),
    ], tip="Chinese has no single word for 'yes'. You answer with the verb: 是 / 不是, 要 / 不要, 有 / 沒有."),
    L("u1l4", "When you're stuck", [
        I("tingbudong", "我:wǒ 聽不懂:tīng-bù-dǒng", "I don't understand (what I hear)", "🤷",
          lit="I listen but don't understand"),
        I("zaishuo", "請:qǐng 再:zài 說:shuō 一次:yí-cì", "please say it again", "🔁"),
        I("manyidian", "請:qǐng 說:shuō 慢:màn 一點:yì-diǎn", "please speak more slowly", "🐢"),
        I("yingwenma", "你:nǐ 會:huì 說:shuō 英文:yīng-wén 嗎:ma ？", "do you speak English?", "🗣️"),
        I("yidiandian", "我:wǒ 會:huì 說:shuō 一點點:yì-diǎn-diǎn 中文:zhōng-wén", "I speak a little Chinese", "🤏"),
        I("zaixue", "我:wǒ 在:zài 學:xué 中文:zhōng-wén", "I'm learning Chinese", "📚"),
    ], tip="嗎 (ma) at the end turns a sentence into a yes/no question."),
])

# ---------------------------------------------------------------- Unit 2
U("u2", "About me", "Name, country, job", "basics", "me", "#3A86FF", [
    L("u2l1", "I, you, she", [
        I("wo", "我:wǒ", "I / me", "🙋‍♂️"),
        I("ni", "你:nǐ", "you", "🫵"),
        I("ta_she", "她:tā", "she / her", "👩", note="他 (he) and 她 (she) sound exactly the same: tā."),
        I("ta_he", "他:tā", "he / him", "👨"),
        I("women", "我們:wǒ-men", "we / us", "🙌"),
        I("nimen", "你們:nǐ-men", "you (all)", "👥"),
    ]),
    L("u2l2", "Names", [
        I("wojiao", "我:wǒ 叫:jiào", "my name is… (I'm called…)", "📛", accept=["我叫*"],
          note="Say your name after it: 我叫 + name."),
        I("mingzi", "名字:míng-zi", "name", "🏷️"),
        I("jiaoshenme", "你:nǐ 叫:jiào 什麼:shén-me 名字:míng-zi ？", "what's your name?", "🙋", pq=False),
        I("renshini", "很:hěn 高興:gāo-xìng 認識:rèn-shì 你:nǐ", "nice to meet you", "🤝"),
    ], tip="Word order is like English: 我 (I) 叫 (am called) + name."),
    L("u2l3", "Where I'm from", [
        I("narren", "你:nǐ 是:shì 哪裡:nǎ-lǐ 人:rén ？", "where are you from?", "🌏", lit="you are where person?"),
        I("yindu", "印度:yìn-dù", "India", "🪷"),
        I("yinduren", "我:wǒ 是:shì 印度:yìn-dù 人:rén", "I'm Indian", "🙋‍♂️", pq=False, accept=["我是*人"],
          note="Swap in your country: 英國 Yīngguó (UK), 美國 Měiguó (USA)."),
        I("taiwan", "台灣:tái-wān", "Taiwan", "🏝️"),
        I("taibei", "台北:tái-běi", "Taipei", "🏙️"),
        I("yingguo", "英國:yīng-guó", "the UK", "💂", pq=False),
        I("meiguo", "美國:měi-guó", "the USA", "🗽"),
        I("tazhutaibei", "她:tā 住:zhù 在:zài 台北:tái-běi", "she lives in Taipei", "🏠"),
    ]),
    L("u2l4", "Work & languages", [
        I("zuoshenme", "你:nǐ 做:zuò 什麼:shén-me 工作:gōng-zuò ？", "what do you do for work?", "💼"),
        I("gongchengshi", "我:wǒ 是:shì 工程師:gōng-chéng-shī", "I'm an engineer", "👨‍💻", accept=["我是*"]),
        I("shangban", "我:wǒ 在:zài 公司:gōng-sī 上班:shàng-bān", "I work at a company", "🏢"),
        I("xuesheng", "我:wǒ 是:shì 學生:xué-shēng", "I'm a student", "🎓"),
        I("zhongwen", "中文:zhōng-wén", "Chinese (language)", "🀄"),
        I("yingwen", "英文:yīng-wén", "English (language)", "🔤"),
    ]),
])

# ---------------------------------------------------------------- Unit 3
U("u3", "Her family", "Mom, dad, siblings, grandparents", "family", "family", "#E85D9E", [
    L("u3l1", "Mom & dad", [
        I("baba", "爸爸:bà-ba", "dad", "👨", pq=False),
        I("mama", "媽媽:mā-ma", "mom", "👩", pq=False),
        I("bama", "爸媽:bà-mā", "parents (mom and dad)", "👨👩"),
        I("jiaren", "家人:jiā-rén", "family (members)", "🫂"),
        I("jia", "家:jiā", "home / family", "🏠", pq=False),
        I("nvpengyou", "女朋友:nǚ-péng-yǒu", "girlfriend", "👩❤️", note="Taiwan says péngyǒu with a full 3rd tone."),
        I("nanpengyou", "男朋友:nán-péng-yǒu", "boyfriend", "🙋‍♂️", pq=False),
    ]),
    L("u3l2", "Her parents", [
        I("tamama", "她:tā 的:de 媽媽:mā-ma", "her mom", "👩", pq=False),
        I("tababa", "她:tā 的:de 爸爸:bà-ba", "her dad", "👨", pq=False),
        I("shushu", "叔叔:shú-shu", "uncle (what you call her dad)", "👨‍🦳",
          note="In Taiwan 叔 is said shú. Calling her dad 叔叔 is warm and polite."),
        I("ayi", "阿姨:ā-yí", "auntie (what you call her mom)", "👩‍🦰"),
        I("shushuhao", "叔叔:shú-shu 好:hǎo", "hello, uncle!", "🙇‍♂️", pq=False),
        I("ayihao", "阿姨:ā-yí 好:hǎo", "hello, auntie!", "🙇‍♂️", pq=False),
        I("bofu", "伯父:bó-fù", "uncle (formal, for her dad)", "👔", note="More formal than 叔叔. Both are fine."),
        I("bomu", "伯母:bó-mǔ", "auntie (formal, for her mom)", "👗"),
    ], tip="的 (de) works like 's: 她的媽媽 = her mom. Greet elders with their title + 好."),
    L("u3l3", "Brothers & sisters", [
        I("gege", "哥哥:gē-ge", "older brother", "👦", pq=False),
        I("jiejie", "姐姐:jiě-jie", "older sister", "👧", pq=False),
        I("didi", "弟弟:dì-di", "younger brother", "🧒", pq=False),
        I("meimei", "妹妹:mèi-mei", "younger sister", "👶", pq=False),
        I("xiongdijiemei", "兄弟姐妹:xiōng-dì-jiě-mèi", "brothers and sisters", "👧👦"),
    ], tip="Chinese always says older or younger: 哥哥 / 弟弟, 姐姐 / 妹妹."),
    L("u3l4", "Grandparents", [
        I("yeye", "爺爺:yé-ye", "grandpa (dad's side)", "👴"),
        I("nainai", "奶奶:nǎi-nai", "grandma (dad's side)", "👵"),
        I("waigong", "外公:wài-gōng", "grandpa (mom's side)", "👴", pq=False),
        I("waipo", "外婆:wài-pó", "grandma (mom's side)", "👵", pq=False),
        I("nin", "您:nín", "you (polite)", "🙇", note="For grandparents or formal moments."),
        I("shentihao", "您:nín 身體:shēn-tǐ 好:hǎo 嗎:ma ？", "how is your health? (to an elder)", "💗"),
    ], tip="Call her grandparents what she calls them. Many Taiwanese grandparents are 阿公 / 阿嬤 (Taiwanese) — see Taiwanese words in Phrases."),
])

# ---------------------------------------------------------------- Unit 4
U("u4", "Meeting her parents", "The door, the gift, goodbye", "family", "door", "#F28C28", [
    L("u4l1", "At the door", [
        I("nilaile", "你:nǐ 來:lái 了:le ！", "you're here! (welcome)", "😊", pq=False),
        I("qingjin", "請:qǐng 進:jìn", "please come in", "🚪"),
        I("huanying", "歡迎:huān-yíng", "welcome", "🤗"),
        I("darao", "打擾:dǎ-rǎo 了:le", "sorry to bother you (entering a home)", "🙇",
          note="A polite thing to say as you step inside."),
        I("tuoxie", "要:yào 脫鞋:tuō-xié 嗎:ma ？", "should I take off my shoes?", "👟"),
        I("qingzuo", "請:qǐng 坐:zuò", "please sit down", "🪑"),
    ], tip="了 (le) marks a change or something that just happened: 你來了！ = You've come!"),
    L("u4l2", "Introducing yourself", [
        I("shushuayihao", "叔叔:shú-shu 好:hǎo ， 阿姨:ā-yí 好:hǎo", "hello uncle, hello auntie", "🙇‍♂️", pq=False),
        I("wonanpengyou", "我:wǒ 是:shì 她:tā 的:de 男朋友:nán-péng-yǒu", "I'm her boyfriend", "💕"),
        I("chucijianmian", "初次:chū-cì 見面:jiàn-miàn", "meeting for the first time", "✨"),
        I("qingduozhijiao", "請:qǐng 多:duō 指教:zhǐ-jiào", "please be kind to me (polite intro)", "🙇",
          note="Said at the end of a first introduction. Very polite — perfect for her parents.", pq=False),
        I("renshinimen", "很:hěn 高興:gāo-xìng 認識:rèn-shì 你們:nǐ-men", "very happy to meet you all", "😊", pq=False),
        I("changshuodao", "她:tā 常常:cháng-cháng 說到:shuō-dào 你們:nǐ-men", "she often talks about you", "💬"),
    ]),
    L("u4l3", "Giving a gift", [
        I("xinyi", "這:zhè 是:shì 一點:yì-diǎn 小:xiǎo 心意:xīn-yì", "this is a small gift for you", "🎁",
          lit="this is a little token of my feelings", note="Hand it over with both hands."),
        I("liwu", "禮物:lǐ-wù", "gift", "🎀"),
        I("taikeqi", "你:nǐ 太:tài 客氣:kè-qì 了:le", "you're too kind (you shouldn't have)", "🥰"),
        I("yinggaide", "應該:yīng-gāi 的:de", "it's the least I can do", "🙂", reply_to="taikeqi"),
        I("shuiguo", "水果:shuǐ-guǒ", "fruit", "🍎"),
        I("cha", "茶:chá", "tea", "🍵"),
    ], tip="Good gifts: a fruit box, tea, pastries, or something from your home country. Never a clock!"),
    L("u4l4", "Compliments & thanks", [
        I("jiapiaoliang", "你們:nǐ-men 家:jiā 很:hěn 漂亮:piào-liàng", "your home is beautiful", "🏡"),
        I("zhaodai", "謝謝:xiè-xie 你們:nǐ-men 的:de 招待:zhāo-dài", "thank you for your hospitality", "🙏", pq=False),
        I("jintiankaixin", "我:wǒ 今天:jīn-tiān 很:hěn 開心:kāi-xīn", "I'm very happy today", "😄"),
        I("bangmang", "我:wǒ 來:lái 幫忙:bāng-máng", "let me help", "🧽",
          note="Offer to help clear the table. They'll probably say no — offering is what counts."),
        I("buyongbuyong", "不用:bú-yòng 不用:bú-yòng", "no need, no need", "🙅", pq=False),
    ]),
    L("u4l5", "Saying goodbye", [
        I("gaizoule", "我:wǒ 該:gāi 走:zǒu 了:le", "I should get going", "🚶‍♂️"),
        I("xiacijian", "下次:xià-cì 見:jiàn", "see you next time", "👋", pq=False),
        I("youkonglai", "有空:yǒu-kòng 再:zài 來:lái 玩:wán", "come again when you're free", "🏠", pq=False),
        I("lushangxiaoxin", "路上:lù-shàng 小心:xiǎo-xīn", "take care on the way", "🚗"),
        I("zailaide", "我:wǒ 會:huì 再:zài 來:lái 的:de", "I'll come again", "🔁", reply_to="youkonglai"),
        I("zhaogu", "謝謝:xiè-xie 你們:nǐ-men 的:de 照顧:zhào-gù", "thank you for looking after me", "🤗"),
    ]),
], roleplays=["rp_door", "rp_goodbye"])

# ---------------------------------------------------------------- Unit 5
U("u5", "Numbers & money", "Count, pay, age", "basics", "money", "#2A9D8F", [
    L("u5l1", "1 to 5", [
        I("n1", "一:yī", "one", "1️⃣"),
        I("n2", "二:èr", "two", "2️⃣"),
        I("n3", "三:sān", "three", "3️⃣"),
        I("n4", "四:sì", "four", "4️⃣", note="Sounds like 死 (death), so people avoid it in gifts and money."),
        I("n5", "五:wǔ", "five", "5️⃣"),
        I("n0", "零:líng", "zero", "0️⃣"),
    ]),
    L("u5l2", "6 to 10", [
        I("n6", "六:liù", "six", "6️⃣"),
        I("n7", "七:qī", "seven", "7️⃣"),
        I("n8", "八:bā", "eight", "8️⃣", note="Lucky! It sounds like 發 (to prosper)."),
        I("n9", "九:jiǔ", "nine", "9️⃣"),
        I("n10", "十:shí", "ten", "🔟"),
        I("liang", "兩:liǎng", "two (of something)", "✌️", note="Use 兩 before a measure word: 兩個 (two of them), 兩位 (two people)."),
    ]),
    L("u5l3", "Bigger numbers", [
        I("n11", "十一:shí-yī", "eleven", "1️⃣1️⃣"),
        I("n20", "二十:èr-shí", "twenty", "2️⃣0️⃣"),
        I("n100", "一百:yì-bǎi", "one hundred", "💯"),
        I("n1000", "一千:yì-qiān", "one thousand", "🔢"),
        I("jige", "幾:jǐ 個:ge ？", "how many?", "🤔"),
        I("yige", "一:yí 個:ge", "one (of something)", "☝️"),
    ], tip="Numbers build like Lego: 十一 = 10+1, 二十 = 2×10, 二十五 = 25."),
    L("u5l4", "How much?", [
        I("duoshaoqian", "多少:duō-shǎo 錢:qián ？", "how much is it?", "💰"),
        I("kuai", "塊:kuài", "dollar (NT$)", "🪙", note="Say 塊 when talking; 元 (yuán) is on signs and receipts."),
        I("yibaikuai", "一百:yì-bǎi 塊:kuài", "100 dollars", "💵"),
        I("taiguile", "太:tài 貴:guì 了:le", "too expensive", "😱"),
        I("pianyi", "可以:kě-yǐ 便宜:pián-yí 一點:yì-diǎn 嗎:ma ？", "can you make it a bit cheaper?", "📉",
          note="Fine at markets, not in shops or restaurants."),
        I("qian", "錢:qián", "money", "💸", pq=False),
    ]),
    L("u5l5", "Age & years", [
        I("jisui", "你:nǐ 幾:jǐ 歲:suì ？", "how old are you?", "🎂", pq=False),
        I("sanshisui", "我:wǒ 三十:sān-shí 歲:suì", "I'm 30 (years old)", "🧑", pq=False, accept=["我*歲"], reply_to="jisui"),
        I("nian", "年:nián", "year", "🗓️"),
        I("zaiyiqi", "在一起:zài-yì-qǐ", "together (as a couple)", "💞"),
        I("lianggnian", "我們:wǒ-men 在一起:zài-yì-qǐ 兩:liǎng 年:nián 了:le", "we've been together for two years", "💞",
          pq=False, accept=["我們在一起*了", "*年了"]),
    ], tip="Age needs no verb: 我 + number + 歲."),
])

# ---------------------------------------------------------------- Unit 6
U("u6", "Dinner with her family", "Eat, praise, toast", "family", "dinner", "#D62828", [
    L("u6l1", "Let's eat", [
        I("chifan", "吃飯:chī-fàn", "eat (a meal)", "🍽️"),
        I("kaidongle", "開動:kāi-dòng 了:le", "let's eat! (said before starting)", "🥢", pq=False,
          note="Wait for the elders to start first."),
        I("kuaizi", "筷子:kuài-zi", "chopsticks", "🥢"),
        I("wan", "碗:wǎn", "bowl", "🥣"),
        I("baifan", "白飯:bái-fàn", "(steamed) rice", "🍚"),
        I("tang", "湯:tāng", "soup", "🍲"),
        I("cai", "菜:cài", "dish / food / vegetables", "🥬"),
    ]),
    L("u6l2", "It's delicious!", [
        I("haochi", "好吃:hǎo-chī", "delicious (food)", "😋"),
        I("henhaochi", "很:hěn 好吃:hǎo-chī", "it's very delicious", "😋", pq=False),
        I("ayizhude", "阿姨:ā-yí 煮:zhǔ 的:de 菜:cài 很:hěn 好吃:hǎo-chī", "auntie's cooking is delicious", "👩‍🍳",
          note="Say this at least once. It will be remembered."),
        I("haohe", "好喝:hǎo-hē", "tasty (drink)", "🧃"),
        I("zheshishenme", "這:zhè 是:shì 什麼:shén-me ？", "what is this?", "❔"),
        I("henxihuan", "我:wǒ 很:hěn 喜歡:xǐ-huān", "I really like it", "❤️"),
    ]),
    L("u6l3", "Eat more!", [
        I("duochi", "多:duō 吃:chī 一點:yì-diǎn", "eat more! (have some more)", "🍛",
          note="You'll hear this a lot. It means they like you."),
        I("chibaole", "我:wǒ 吃飽:chī-bǎo 了:le", "I'm full", "😌", reply_to="duochi"),
        I("zijilai", "我:wǒ 自己:zì-jǐ 來:lái", "I'll help myself", "🙋", pq=False),
        I("zaichi", "我:wǒ 可以:kě-yǐ 再:zài 吃:chī 一點:yì-diǎn 嗎:ma ？", "can I have a bit more?", "🙏", pq=False),
        I("buyongle", "不用:bú-yòng 了:le ， 謝謝:xiè-xie", "no need, thank you", "🙅", pq=False),
        I("goule", "夠:gòu 了:le", "that's enough", "✋"),
    ], tip="一點 (yìdiǎn) = a little. 多吃一點 = eat a little more."),
    L("u6l4", "Drinks & toasts", [
        I("ganbei", "乾杯:gān-bēi", "cheers! (bottoms up)", "🍻"),
        I("suiyi", "隨意:suí-yì", "drink as you like (just a sip)", "🥂"),
        I("shui", "水:shuǐ", "water", "💧"),
        I("pijiu", "啤酒:pí-jiǔ", "beer", "🍺"),
        I("buhejiu", "我:wǒ 不:bù 喝:hē 酒:jiǔ", "I don't drink alcohol", "🚱"),
        I("hecha", "喝:hē 茶:chá", "drink tea", "🍵", pq=False),
    ], tip="When you toast an elder, hold your glass a little lower than theirs."),
    L("u6l5", "What I eat", [
        I("chisu", "我:wǒ 吃:chī 素:sù", "I'm vegetarian", "🥦", note="Taiwan is very vegetarian-friendly: look for 素食 (sùshí)."),
        I("buchiniurou", "我:wǒ 不:bù 吃:chī 牛肉:niú-ròu", "I don't eat beef", "🐄",
          note="Many older Taiwanese don't eat beef either, so nobody will mind."),
        I("nengchila", "我:wǒ 很:hěn 能:néng 吃:chī 辣:là", "I can handle spicy food", "🔥"),
        I("butainengla", "我:wǒ 不太:bú-tài 能:néng 吃:chī 辣:là", "I can't handle spicy food well", "😰", pq=False),
        I("rou", "肉:ròu", "meat", "🍖"),
        I("yu", "魚:yú", "fish", "🐟"),
        I("jidan", "雞蛋:jī-dàn", "egg", "🥚"),
    ]),
], roleplays=["rp_dinner"])

# ---------------------------------------------------------------- Unit 7
U("u7", "Questions they'll ask", "Understand and answer", "family", "questions", "#7B2CBF", [
    L("u7l1", "How did you meet?", [
        I("zenmerenshi", "你們:nǐ-men 怎麼:zěn-me 認識:rèn-shì 的:de ？", "how did you two meet?", "💞", pq=False),
        I("wanglu", "我們:wǒ-men 在:zài 網路:wǎng-lù 上:shàng 認識:rèn-shì 的:de", "we met online", "💻",
          reply_to="zenmerenshi", accept=["我們*認識的"]),
        I("tongshi", "我們:wǒ-men 是:shì 同事:tóng-shì", "we're colleagues", "🏢", pq=False, reply_to="zenmerenshi"),
        I("jieshao", "朋友:péng-yǒu 介紹:jiè-shào 的:de", "a friend introduced us", "🤝", pq=False, reply_to="zenmerenshi"),
        I("duojiu", "你們:nǐ-men 在一起:zài-yì-qǐ 多久:duō-jiǔ 了:le ？", "how long have you been together?", "⌛"),
    ]),
    L("u7l2", "Your family", [
        I("jigeren", "你:nǐ 家:jiā 有:yǒu 幾:jǐ 個:ge 人:rén ？", "how many people are in your family?", "🫂", pq=False),
        I("sigeren", "我:wǒ 家:jiā 有:yǒu 四:sì 個:ge 人:rén", "there are four of us in my family", "4️⃣", pq=False,
          reply_to="jigeren", accept=["我家有*個人", "*個人"]),
        I("bamahaoma", "你:nǐ 爸媽:bà-mā 好:hǎo 嗎:ma ？", "how are your parents?", "👴", pq=False),
        I("douhenhao", "他們:tā-men 都:dōu 很:hěn 好:hǎo", "they're both doing well", "😊", pq=False, reply_to="bamahaoma"),
        I("youxiongdi", "你:nǐ 有:yǒu 兄弟姐妹:xiōng-dì-jiě-mèi 嗎:ma ？", "do you have brothers or sisters?", "👧👦", pq=False),
        I("yigegege", "我:wǒ 有:yǒu 一:yí 個:ge 哥哥:gē-ge", "I have an older brother", "👦", pq=False,
          reply_to="youxiongdi", accept=["我有*"]),
    ]),
    L("u7l3", "Where & what", [
        I("zhunali", "你:nǐ 住:zhù 在:zài 哪裡:nǎ-lǐ ？", "where do you live?", "🏘️"),
        I("zhuzaiyindu", "我:wǒ 住:zhù 在:zài 印度:yìn-dù", "I live in India", "🏠", pq=False,
          reply_to="zhunali", accept=["我住在*"], note="Swap in your city or country."),
        I("mangbumang", "工作:gōng-zuò 忙:máng 不:bù 忙:máng ？", "is work busy?", "📈",
          note="A-not-A question: 忙不忙 = busy or not busy?"),
        I("haihao", "還好:hái-hǎo", "it's okay / not bad", "🙂", reply_to="mangbumang",
          note="A very Taiwanese answer to almost anything."),
        I("henmang", "很:hěn 忙:máng", "very busy", "😫", reply_to="mangbumang"),
    ], tip="A-not-A questions: 忙不忙? 要不要? 好不好? = busy? want? okay?"),
    L("u7l4", "Taiwan & food", [
        I("xihuantaiwan", "你:nǐ 喜歡:xǐ-huān 台灣:tái-wān 嗎:ma ？", "do you like Taiwan?", "🌴"),
        I("henxihuantaiwan", "我:wǒ 很:hěn 喜歡:xǐ-huān 台灣:tái-wān", "I really like Taiwan", "😍", reply_to="xihuantaiwan"),
        I("chideguan", "你:nǐ 吃:chī 得:de 慣:guàn 嗎:ma ？", "are you used to the food here?", "🍜"),
        I("chideguanA", "吃:chī 得:de 慣:guàn ， 都:dōu 很:hěn 好吃:hǎo-chī", "yes, everything is delicious", "😋",
          pq=False, reply_to="chideguan"),
        I("huiyongkuaizi", "你:nǐ 會:huì 用:yòng 筷子:kuài-zi 嗎:ma ？", "can you use chopsticks?", "🥢", pq=False),
        I("huiyidian", "會:huì 一點:yì-diǎn", "a little", "🤏", pq=False, reply_to="huiyongkuaizi"),
    ]),
    L("u7l5", "Compliments & modesty", [
        I("shuodehao", "你:nǐ 中文:zhōng-wén 說:shuō 得:de 很:hěn 好:hǎo", "your Chinese is very good", "👏"),
        I("nali", "哪裡:nǎ-lǐ 哪裡:nǎ-lǐ", "oh, not at all (modest reply)", "😊", pq=False, reply_to="shuodehao",
          lit="where? where?", note="The classic polite way to accept a compliment."),
        I("haizaixue", "還:hái 在:zài 學:xué", "I'm still learning", "📖", reply_to="shuodehao"),
        I("henshuai", "你:nǐ 很:hěn 帥:shuài", "you're handsome", "😎"),
        I("tahenpiaoliang", "她:tā 很:hěn 漂亮:piào-liàng", "she is beautiful", "💐"),
    ], tip="得 (de) links a verb to how well it's done: 說得很好 = speaks very well."),
    L("u7l6", "The big questions", [
        I("shenmeshihouhuiqu", "你:nǐ 什麼:shén-me 時候:shí-hòu 回去:huí-qù ？", "when are you going back?", "🛫"),
        I("xiagexingqi", "下:xià 個:ge 星期:xīng-qí", "next week", "📅", reply_to="shenmeshihouhuiqu",
          note="Taiwan says xīngqí, with a rising second syllable."),
        I("jiehun", "你們:nǐ-men 什麼:shén-me 時候:shí-hòu 結婚:jié-hūn ？", "when are you getting married?", "💍"),
        I("haizaijihua", "我們:wǒ-men 還:hái 在:zài 計畫:jì-huà", "we're still planning", "📝", reply_to="jiehun"),
        I("shunqiziran", "順其自然:shùn-qí-zì-rán", "we'll let it happen naturally", "🍃", reply_to="jiehun"),
        I("zhaoguta", "我:wǒ 會:huì 好好:hǎo-hǎo 照顧:zhào-gù 她:tā", "I'll take good care of her", "🫶",
          note="The sentence her parents most want to hear."),
    ]),
], roleplays=["rp_questions"])

# ---------------------------------------------------------------- Unit 8
U("u8", "Bubble tea & night markets", "Order food and drinks", "taipei", "boba", "#8D5524", [
    L("u8l1", "Bubble tea", [
        I("zhenzhunaicha", "珍珠奶茶:zhēn-zhū-nǎi-chá", "bubble tea (pearl milk tea)", "🧋"),
        I("yibei", "一:yì 杯:bēi", "one cup (of)", "🥤"),
        I("yaoyibeinaicha", "我:wǒ 要:yào 一:yì 杯:bēi 珍珠奶茶:zhēn-zhū-nǎi-chá", "I'd like a bubble tea", "🧋", pq=False),
        I("bantang", "半糖:bàn-táng", "half sugar", "🍯"),
        I("wutang", "無糖:wú-táng", "no sugar", "🚫", pq=False),
        I("shaobing", "少冰:shǎo-bīng", "less ice", "🧊"),
        I("qubing", "去冰:qù-bīng", "no ice", "🧊", pq=False),
        I("dabei", "大:dà 杯:bēi", "large (size)", "🥤", pq=False),
    ], tip="Order like a local: drink + sugar + ice. 珍珠奶茶，半糖少冰！"),
    L("u8l2", "Night market food", [
        I("yeshi", "夜市:yè-shì", "night market", "🌃"),
        I("xiaolongbao", "小籠包:xiǎo-lóng-bāo", "soup dumplings", "🥟"),
        I("niuroumian", "牛肉麵:niú-ròu-miàn", "beef noodle soup", "🍜"),
        I("jipai", "雞排:jī-pái", "fried chicken cutlet", "🍗"),
        I("choudoufu", "臭豆腐:chòu-dòu-fu", "stinky tofu", "🧆", pq=False),
        I("mangguobing", "芒果冰:máng-guǒ-bīng", "mango shaved ice", "🥭"),
        I("zhege", "這:zhè 個:ge", "this one", "👇", note="You'll often hear it said zhèi ge in Taiwan."),
        I("nage", "那:nà 個:ge", "that one", "👉"),
    ]),
    L("u8l3", "Ordering at a stall", [
        I("woyaozhege", "我:wǒ 要:yào 這:zhè 個:ge", "I'll have this one", "👆"),
        I("liangge", "兩:liǎng 個:ge", "two of them", "✌️", pq=False),
        I("yaolama", "要:yào 辣:là 嗎:ma ？", "do you want it spicy?", "🌶️", pq=False),
        I("buyaola", "不要:bú-yào 辣:là", "not spicy, please", "🙅", pq=False, reply_to="yaolama"),
        I("xiaola", "小:xiǎo 辣:là", "a little spicy", "🌶️", pq=False, reply_to="yaolama"),
        I("yaoqiema", "要:yào 切:qiē 嗎:ma ？", "do you want it cut?", "🔪"),
    ]),
    L("u8l4", "At a restaurant", [
        I("jiwei", "幾:jǐ 位:wèi ？", "how many people? (waiter asks)", "👥", pq=False),
        I("liangwei", "兩:liǎng 位:wèi", "two people", "✌️", pq=False, reply_to="jiwei"),
        I("caidan", "菜單:cài-dān", "menu", "📋"),
        I("neiyonghaishiwaidai", "內用:nèi-yòng 還是:hái-shì 外帶:wài-dài ？", "for here or to go?", "🍽️", pq=False),
        I("neiyong", "內用:nèi-yòng", "for here", "🪑", reply_to="neiyonghaishiwaidai"),
        I("waidai", "外帶:wài-dài", "to go (takeaway)", "🥡", reply_to="neiyonghaishiwaidai"),
        I("maidan", "買單:mǎi-dān", "the bill, please", "🧾", note="Also 結帳 (jiézhàng). Many places want you to pay at the counter."),
    ], tip="還是 (háishì) = 'or' in questions: 內用還是外帶? = here or to go?"),
    L("u8l5", "Taste words", [
        I("la", "辣:là", "spicy", "🌶️"),
        I("tian", "甜:tián", "sweet", "🍰"),
        I("xian", "鹹:xián", "salty", "🧂"),
        I("suan", "酸:suān", "sour", "🍋"),
        I("haoxiang", "好:hǎo 香:xiāng", "smells so good", "👃", pq=False),
        I("sushi", "有:yǒu 沒有:méi-yǒu 素食:sù-shí ？", "do you have vegetarian food?", "🥗"),
    ]),
], roleplays=["rp_boba", "rp_nightmarket", "rp_restaurant"])

# ---------------------------------------------------------------- Unit 9
U("u9", "Getting around Taipei", "MRT, taxis, directions", "taipei", "mrt", "#0077B6", [
    L("u9l1", "The MRT", [
        I("jieyun", "捷運:jié-yùn", "MRT (metro)", "🚇"),
        I("jieyunzhan", "捷運站:jié-yùn-zhàn", "MRT station", "🚉"),
        I("youyouka", "悠遊卡:yōu-yóu-kǎ", "EasyCard (transit card)", "🎫",
          note="Tap it for the MRT, buses, and even at 7-Eleven."),
        I("xiayizhan", "下:xià 一:yí 站:zhàn", "next stop", "⏭️"),
        I("zainali", "在:zài 哪裡:nǎ-lǐ ？", "where is it?", "📍"),
        I("jieyunzhanzainali", "捷運站:jié-yùn-zhàn 在:zài 哪裡:nǎ-lǐ ？", "where's the MRT station?", "🚇", pq=False),
    ]),
    L("u9l2", "Directions", [
        I("zuozhuan", "左轉:zuǒ-zhuǎn", "turn left", "⬅️"),
        I("youzhuan", "右轉:yòu-zhuǎn", "turn right", "➡️"),
        I("zhizou", "直走:zhí-zǒu", "go straight", "⬆️"),
        I("henjin", "很:hěn 近:jìn", "very close", "🤏", pq=False),
        I("henyuan", "很:hěn 遠:yuǎn", "very far", "🛣️"),
        I("zenmezou", "怎麼:zěn-me 走:zǒu ？", "how do I get there?", "🗺️"),
        I("zoulu", "走路:zǒu-lù", "walk (on foot)", "🚶"),
    ]),
    L("u9l3", "Taxi", [
        I("jichengche", "計程車:jì-chéng-chē", "taxi", "🚕", note="Taiwan's taxis are yellow."),
        I("qingdao101", "請:qǐng 到:dào 台北:tái-běi 一零一:yī-líng-yī", "please take me to Taipei 101", "🏙️",
          pq=False, accept=["請到*"]),
        I("zaizhelitng", "在:zài 這裡:zhè-lǐ 停:tíng", "stop here", "🛑"),
        I("jichang", "機場:jī-chǎng", "airport", "✈️"),
        I("huochezhan", "火車站:huǒ-chē-zhàn", "train station", "🚆"),
        I("gaotie", "高鐵:gāo-tiě", "high-speed rail", "🚄"),
    ], tip="請到 + place = please go to … Show the driver the address too (tap Show in Phrases)."),
    L("u9l4", "Places", [
        I("cesuo", "廁所:cè-suǒ", "toilet", "🚻"),
        I("xishoujian", "洗手間:xǐ-shǒu-jiān 在:zài 哪裡:nǎ-lǐ ？", "where's the restroom?", "🧻", pq=False),
        I("fandian", "飯店:fàn-diàn", "hotel", "🏨", note="In Taiwan 飯店 usually means hotel, not restaurant."),
        I("yiyuan", "醫院:yī-yuàn", "hospital", "🏥"),
        I("bianlishangdian", "便利商店:biàn-lì-shāng-diàn", "convenience store", "🏪"),
        I("xiaoqi", "小七:xiǎo-qī", "7-Eleven (nickname)", "🏪", pq=False, note="Locals call 7-Eleven 小七, 'little seven'."),
    ]),
], roleplays=["rp_taxi", "rp_directions", "rp_hotel"])

# ---------------------------------------------------------------- Unit 10
U("u10", "7-Eleven & shopping", "What the cashier says", "taipei", "store", "#2B9348", [
    L("u10l1", "At the checkout", [
        I("huanyingguanglin", "歡迎光臨:huān-yíng-guāng-lín", "welcome! (shops say it when you walk in)", "🔔"),
        I("yaodaizima", "要:yào 袋子:dài-zi 嗎:ma ？", "do you need a bag?", "🛍️"),
        I("buyongxiexie", "不用:bú-yòng ， 謝謝:xiè-xie", "no, thanks", "🙅", pq=False, reply_to="yaodaizima"),
        I("yaojiarema", "要:yào 加熱:jiā-rè 嗎:ma ？", "should I heat it up?", "♨️"),
        I("mafanni", "好:hǎo ， 麻煩:má-fán 你:nǐ", "yes, please (thanks for the trouble)", "🙏", pq=False,
          reply_to="yaojiarema"),
        I("zaijuma", "有:yǒu 載具:zài-jù 嗎:ma ？", "do you have an e-receipt carrier?", "📱",
          note="Taiwan's e-receipt barcode. Visitors just say 沒有 (no)."),
        I("meiyouxiexie", "沒有:méi-yǒu ， 謝謝:xiè-xie", "no (I don't), thanks", "🚫", pq=False, reply_to="zaijuma"),
    ]),
    L("u10l2", "Paying", [
        I("yigong89", "一共:yí-gòng 八十九:bā-shí-jiǔ 塊:kuài", "89 dollars altogether", "💵", pq=False,
          note="Listen for the number after 一共 (altogether)."),
        I("shuaka", "可以:kě-yǐ 刷卡:shuā-kǎ 嗎:ma ？", "can I pay by card?", "💳"),
        I("xianjin", "現金:xiàn-jīn", "cash", "💵"),
        I("yongyouyouka", "可以:kě-yǐ 用:yòng 悠遊卡:yōu-yóu-kǎ 嗎:ma ？", "can I use EasyCard?", "🎫", pq=False),
        I("zhaoni", "找:zhǎo 你:nǐ 十一:shí-yī 塊:kuài", "here's 11 dollars change", "🪙", pq=False),
        I("fapiao", "發票:fā-piào", "receipt", "🧾", note="Keep it! Taiwanese receipts double as lottery tickets."),
    ]),
    L("u10l3", "Shopping", [
        I("zhishikankan", "我:wǒ 只是:zhǐ-shì 看看:kàn-kan", "I'm just looking", "👀"),
        I("zhegeduoshao", "這:zhè 個:ge 多少:duō-shǎo 錢:qián ？", "how much is this?", "🏷️"),
        I("shichuan", "可以:kě-yǐ 試穿:shì-chuān 嗎:ma ？", "can I try it on?", "👕"),
        I("taidale", "太:tài 大:dà 了:le", "too big", "🐘"),
        I("taixiaole", "太:tài 小:xiǎo 了:le", "too small", "🐜"),
        I("mai3", "買:mǎi", "buy", "🛒", note="買 mǎi = buy, 賣 mài = sell. Tones matter!"),
        I("mai4", "賣:mài", "sell", "🏪", pq=False),
    ]),
], roleplays=["rp_seven"])

# ---------------------------------------------------------------- Unit 13
U("u13", "New Year in Taipei", "Countdown, fireworks, wishes", "family", "newyear", "#C1121F", [
    L("u13l1", "Countdown night", [
        I("kuanian", "跨年:kuà-nián", "New Year's Eve celebration (seeing in the new year)", "🎆"),
        I("daoshu", "倒數:dào-shǔ", "countdown", "⏳", pq=False),
        I("yanhuo", "煙火:yān-huǒ", "fireworks", "🎇"),
        I("kanyanhuo", "我們:wǒ-men 去:qù 看:kàn 煙火:yān-huǒ 吧:ba", "let's go and watch the fireworks", "🏙️"),
        I("renhaoduo", "人:rén 好:hǎo 多:duō", "so many people!", "👥", pq=False),
        I("haopiaoliang", "好:hǎo 漂亮:piào-liàng", "so beautiful!", "😍", pq=False),
        I("yuandan", "元旦:yuán-dàn", "New Year's Day (1 January)", "🗓️", pq=False),
    ], tip="Your trip covers 31 December: Taipei 101 sets off fireworks at midnight. Crowds are huge, so go early. 元旦 (1 January) is a public holiday."),
    L("u13l2", "New Year wishes", [
        I("xinniankuaile", "新年:xīn-nián 快樂:kuài-lè", "Happy New Year!", "🎊"),
        I("xinnianhao", "新年:xīn-nián 好:hǎo", "Happy New Year (greeting)", "🙌", pq=False),
        I("shentijiankang", "身體:shēn-tǐ 健康:jiàn-kāng", "(wishing you) good health", "🍎"),
        I("wanshiruyi", "萬事:wàn-shì 如意:rú-yì", "may everything go your way", "✨"),
        I("xinxiangshicheng", "心想事成:xīn-xiǎng-shì-chéng", "may all your wishes come true", "🌠"),
        I("zhuninjiankang", "祝:zhù 您:nín 身體:shēn-tǐ 健康:jiàn-kāng", "wishing you good health (to an elder)", "🙏", pq=False),
        I("mingnianjian", "明年:míng-nián 見:jiàn", "see you next year!", "👋",
          note="A favourite joke on 31 December — 'next year' is only hours away."),
    ], tip="Wishes come in pairs. To her parents: 新年快樂，身體健康！"),
    L("u13l3", "Lunar New Year talk", [
        I("guonian", "過年:guò-nián", "Lunar New Year (the family holiday)", "🏮",
          note="Lunar New Year 2027 is Saturday 6 February — the biggest family time of the year."),
        I("guonianhuilai", "過年:guò-nián 要:yào 回來:huí-lái 嗎:ma ？", "will you come back for Lunar New Year?", "🧳", pq=False),
        I("shishikan", "我:wǒ 會:huì 試試看:shì-shì-kàn", "I'll try", "🤞", reply_to="guonianhuilai"),
        I("hongbao", "紅包:hóng-bāo", "red envelope (money gift)", "🧧"),
        I("nianyefan", "年夜飯:nián-yè-fàn", "Lunar New Year's Eve family dinner", "🥘"),
        I("gongxifacai", "恭喜:gōng-xǐ 發財:fā-cái", "wishing you prosperity! (Lunar New Year)", "💰", pq=False),
    ]),
    L("u13l4", "Other celebrations", [
        I("shengrikuaile", "生日:shēng-rì 快樂:kuài-lè", "happy birthday", "🎂"),
        I("gongxi", "恭喜:gōng-xǐ", "congratulations", "🎉"),
        I("yilupingan", "一路:yí-lù 平安:píng-ān", "have a safe trip", "🧳", pq=False),
        I("zhunihaoyun", "祝:zhù 你:nǐ 好運:hǎo-yùn", "good luck", "🍀"),
        I("xinkule", "辛苦:xīn-kǔ 了:le", "thanks for all your hard work", "🙇", pq=False,
          note="Say it to whoever cooked, drove, or planned the day."),
    ]),
], roleplays=["rp_newyear"])

# ---------------------------------------------------------------- Unit 11
U("u11", "Small talk", "Weather, feelings, hobbies", "basics", "chat", "#F4A261", [
    L("u11l1", "Weather", [
        I("tianqi", "天氣:tiān-qì", "weather", "⛅"),
        I("haore", "今天:jīn-tiān 好:hǎo 熱:rè", "it's so hot today", "🥵"),
        I("haoleng", "好:hǎo 冷:lěng", "so cold", "🥶"),
        I("xiayule", "下雨:xià-yǔ 了:le", "it's raining", "🌧️"),
        I("yusan", "雨傘:yǔ-sǎn", "umbrella", "☂️", note="Taipei rains a lot. Just don't give one as a gift: 傘 sounds like 散, 'break up'."),
        I("chutaiyang", "出:chū 太陽:tài-yáng 了:le", "the sun's come out", "☀️"),
        I("duochuan", "多:duō 穿:chuān 一點:yì-diǎn", "put on more layers! (wrap up warm)", "🧥",
          note="Late December in Taipei is about 13–19°C and damp. Moms say this as often as 多吃一點."),
    ]),
    L("u11l2", "How I feel", [
        I("kaixin", "開心:kāi-xīn", "happy", "😄"),
        I("leile", "我:wǒ 累:lèi 了:le", "I'm tired", "😴"),
        I("ele", "我:wǒ 餓:è 了:le", "I'm hungry", "🤤"),
        I("kele", "我:wǒ 渴:kě 了:le", "I'm thirsty", "🥤", pq=False),
        I("haobang", "好:hǎo 棒:bàng", "awesome!", "🤩"),
        I("zhendema", "真的:zhēn-de 嗎:ma ？", "really?", "😮"),
    ]),
    L("u11l3", "Likes & hobbies", [
        I("xihuanzuoshenme", "你:nǐ 喜歡:xǐ-huān 做:zuò 什麼:shén-me ？", "what do you like to do?", "🤔", pq=False),
        I("xihuanlvxing", "我:wǒ 喜歡:xǐ-huān 旅行:lǚ-xíng", "I like travelling", "🧳", pq=False,
          reply_to="xihuanzuoshenme", accept=["我喜歡*"]),
        I("kandianying", "看:kàn 電影:diàn-yǐng", "watch movies", "🎬"),
        I("yundong", "運動:yùn-dòng", "exercise / sports", "🏃"),
        I("changge", "唱歌:chàng-gē", "sing (karaoke)", "🎤", note="KTV (karaoke) is a favourite outing with family and friends."),
        I("pashan", "爬山:pá-shān", "go hiking", "🥾", note="Elephant Mountain (象山) has the classic Taipei 101 view."),
        I("lvxing", "旅行:lǚ-xíng", "travel", "🗺️", pq=False),
    ]),
    L("u11l4", "Keep the chat going", [
        I("nine", "你:nǐ 呢:ne ？", "and you?", "🔄"),
        I("woyeshi", "我:wǒ 也:yě 是:shì", "me too", "🙌"),
        I("duia", "對:duì 啊:a", "yeah, exactly", "👍", pq=False),
        I("jiayou", "加油:jiā-yóu", "you can do it! / go for it!", "💪"),
        I("taihaole", "太:tài 好:hǎo 了:le", "great! wonderful!", "🥳"),
        I("meicuo", "沒錯:méi-cuò", "that's right", "✔️", pq=False),
    ], tip="呢 (ne) bounces a question back: 我很好，你呢? = I'm good, and you?"),
])

# ---------------------------------------------------------------- Unit 12
U("u12", "Time & plans", "Days, clock, meeting up", "basics", "clock", "#4361EE", [
    L("u12l1", "Today & tomorrow", [
        I("jintian", "今天:jīn-tiān", "today", "📆"),
        I("mingtian", "明天:míng-tiān", "tomorrow", "🌄", pq=False),
        I("zuotian", "昨天:zuó-tiān", "yesterday", "⏮️", pq=False),
        I("xianzai", "現在:xiàn-zài", "now", "⏰"),
        I("zhoumo", "週末:zhōu-mò", "weekend", "🎈"),
        I("xingqiliu", "星期六:xīng-qí-liù", "Saturday", "6️⃣", pq=False,
          note="Days are numbered: 星期一 = Monday … 星期六 = Saturday, 星期天 = Sunday."),
    ]),
    L("u12l2", "What time?", [
        I("jidian", "現在:xiàn-zài 幾:jǐ 點:diǎn ？", "what time is it?", "🕐"),
        I("sandian", "三:sān 點:diǎn", "three o'clock", "🕒"),
        I("zaoshang", "早上:zǎo-shàng", "morning", "🌄"),
        I("zhongwu", "中午:zhōng-wǔ", "noon", "🌞"),
        I("wanshang", "晚上:wǎn-shàng", "evening / night", "🌃"),
        I("wufenzhong", "五:wǔ 分鐘:fēn-zhōng", "five minutes", "⏱️"),
    ]),
    L("u12l3", "Making plans", [
        I("youkongma", "你:nǐ 明天:míng-tiān 有空:yǒu-kòng 嗎:ma ？", "are you free tomorrow?", "🗓️", pq=False),
        I("yiqiqu", "要:yào 不:bú 要:yào 一起:yì-qǐ 去:qù ？", "want to go together?", "🙌", pq=False),
        I("haoa", "好:hǎo 啊:a", "sure! / okay!", "😃", reply_to="yiqiqu"),
        I("zouba", "我們:wǒ-men 走:zǒu 吧:ba", "let's go", "🏃‍♂️"),
        I("dengwo", "等:děng 我:wǒ 一下:yí-xià", "wait for me a moment", "⏳"),
        I("daole", "我:wǒ 到:dào 了:le", "I'm here (I've arrived)", "🏁"),
    ], tip="要不要…? = do you want to…? The friendliest way to invite someone."),
    L("u12l4", "Keep in touch", [
        I("jialine", "加:jiā LINE:LINE", "add (me) on LINE", "💬",
          note="LINE is THE messaging app in Taiwan. Her family is probably on it."),
        I("paizhao", "拍照:pāi-zhào", "take a photo", "📸"),
        I("bangwomenpai", "可以:kě-yǐ 幫:bāng 我們:wǒ-men 拍照:pāi-zhào 嗎:ma ？", "could you take a photo of us?", "📷"),
        I("xiangnimen", "我:wǒ 會:huì 想:xiǎng 你們:nǐ-men 的:de", "I'll miss you all", "😢"),
        I("baochilianluo", "保持:bǎo-chí 聯絡:lián-luò", "let's keep in touch", "📲"),
    ]),
])

# ---------------------------------------------------------------- Unit 14
U("u14", "Help & health", "Feeling sick, getting lost", "taipei", "help", "#6C757D", [
    L("u14l1", "I don't feel well", [
        I("bushufu", "我:wǒ 不:bù 舒服:shū-fú", "I don't feel well", "🤒"),
        I("toutong", "頭痛:tóu-tòng", "headache", "🤕"),
        I("duzitong", "肚子:dù-zi 痛:tòng", "stomachache", "🤢"),
        I("yaoju", "藥局:yào-jú", "pharmacy", "💊"),
        I("kanyisheng", "我:wǒ 要:yào 看:kàn 醫生:yī-shēng", "I need to see a doctor", "🧑‍⚕️"),
        I("ganmao", "感冒:gǎn-mào", "a cold", "🤧"),
    ]),
    L("u14l2", "Emergencies", [
        I("jiuming", "救命:jiù-mìng", "help!", "🆘"),
        I("milule", "我:wǒ 迷路:mí-lù 了:le", "I'm lost", "🧭"),
        I("bangwo", "可以:kě-yǐ 幫:bāng 我:wǒ 嗎:ma ？", "can you help me?", "🙋", pq=False),
        I("shoujibujian", "我:wǒ 的:de 手機:shǒu-jī 不見:bú-jiàn 了:le", "my phone is missing", "📱"),
        I("jingcha", "警察:jǐng-chá", "police", "👮"),
        I("dageita", "請:qǐng 打:dǎ 給:gěi 她:tā", "please call her", "☎️"),
        I("huzhao", "護照:hù-zhào", "passport", "🛂"),
    ], tip="Emergency numbers in Taiwan: 110 police, 119 ambulance and fire."),
], roleplays=["rp_pharmacy"])


# ================================================================ Roleplays
def NPC(who, spec, en, check=None):
    return dict(who=who, spec=spec, en=en, check=check)


def YOU(en, options, accept=None):
    return dict(who="you", en=en, options=options, accept=accept or [])


def RP(id, title, unit, scene, setting, cast, lines):
    ROLEPLAYS.append(dict(id=id, title=title, unit=unit, scene=scene, setting=setting, cast=cast, lines=lines))


MOM = dict(id="mom", name="Her mom · 阿姨", emoji="👩", pitch=1.12)
DAD = dict(id="dad", name="Her dad · 叔叔", emoji="👨", pitch=0.82)

RP("rp_door", "Arriving at her parents' home", "u4", "door",
   "You ring the bell with a gift in your hands. Her mom opens the door.", [MOM, DAD], [
       NPC("mom", "你:nǐ 來:lái 了:le ！ 快:kuài 請:qǐng 進:jìn ！", "You're here! Come in, come in!"),
       YOU("Greet them both", ["叔叔:shú-shu 好:hǎo ， 阿姨:ā-yí 好:hǎo", "阿姨:ā-yí 好:hǎo ， 叔叔:shú-shu 好:hǎo"]),
       NPC("dad", "歡迎:huān-yíng 歡迎:huān-yíng", "Welcome, welcome!"),
       YOU("Say sorry for the bother (as you step in)", ["打擾:dǎ-rǎo 了:le"]),
       YOU("Give the gift: 'This is a small gift'", ["這:zhè 是:shì 一點:yì-diǎn 小:xiǎo 心意:xīn-yì"]),
       NPC("mom", "哎呀:āi-yā ， 你:nǐ 太:tài 客氣:kè-qì 了:le ！", "Oh my, you're too kind!"),
       YOU("Say it's the least you can do", ["應該:yīng-gāi 的:de"]),
       NPC("mom", "要:yào 脫鞋:tuō-xié 喔:o ， 這:zhè 是:shì 拖鞋:tuō-xié", "Shoes off, please — here are some slippers.",
           check=dict(q="What does she want you to do?", options=["Take off your shoes", "Sit down", "Have some tea"], answer=0)),
       YOU("Say okay, thank you", ["好:hǎo ， 謝謝:xiè-xie", "好:hǎo ， 謝謝:xiè-xie 阿姨:ā-yí"]),
       NPC("dad", "請:qǐng 坐:zuò ， 喝:hē 茶:chá", "Please sit down and have some tea."),
       YOU("Thank him", ["謝謝:xiè-xie 叔叔:shú-shu", "謝謝:xiè-xie"]),
   ])

RP("rp_goodbye", "Saying goodbye", "u4", "door",
   "It's getting late. Time to thank her parents and head home.", [MOM, DAD], [
       YOU("Say you should get going", ["我:wǒ 該:gāi 走:zǒu 了:le"]),
       NPC("mom", "這麼:zhè-me 快:kuài ？ 再:zài 坐:zuò 一下:yí-xià 嘛:ma", "So soon? Stay a little longer!"),
       YOU("Thank them for their hospitality", ["謝謝:xiè-xie 你們:nǐ-men 的:de 招待:zhāo-dài"]),
       NPC("dad", "有空:yǒu-kòng 再:zài 來:lái 玩:wán", "Come again when you're free."),
       YOU("Say you'll come again", ["我:wǒ 會:huì 再:zài 來:lái 的:de", "好:hǎo ， 下次:xià-cì 見:jiàn"]),
       NPC("mom", "路上:lù-shàng 小心:xiǎo-xīn 喔:o ！", "Be careful on the way!"),
       YOU("Say goodbye to both", ["叔叔:shú-shu 再見:zài-jiàn ， 阿姨:ā-yí 再見:zài-jiàn", "謝謝:xiè-xie ， 再見:zài-jiàn"]),
   ])

RP("rp_dinner", "Dinner with her family", "u6", "dinner",
   "The table is full of dishes. Her mom has been cooking all afternoon.", [MOM, DAD], [
       NPC("mom", "來:lái ， 吃飯:chī-fàn 了:le ！", "Come, dinner's ready!"),
       YOU("Thank her mom", ["謝謝:xiè-xie 阿姨:ā-yí"]),
       NPC("dad", "開動:kāi-dòng 了:le ！ 不要:bú-yào 客氣:kè-qì", "Let's eat! Don't be shy."),
       NPC("mom", "這:zhè 是:shì 滷肉飯:lǔ-ròu-fàn ， 你:nǐ 吃:chī 吃:chī 看:kàn", "This is braised pork rice — try it."),
       YOU("Say it's delicious", ["很:hěn 好吃:hǎo-chī", "好:hǎo 好吃:hǎo-chī",
                                  "阿姨:ā-yí 煮:zhǔ 的:de 菜:cài 很:hěn 好吃:hǎo-chī"]),
       NPC("mom", "好吃:hǎo-chī 就:jiù 多:duō 吃:chī 一點:yì-diǎn ！", "If you like it, eat more!"),
       NPC("dad", "會:huì 不:bú 會:huì 太:tài 辣:là ？", "Is it too spicy?",
           check=dict(q="What is her dad asking?", options=["If it's too spicy", "If you want rice", "If you're full"], answer=0)),
       YOU("Say no, it's fine", ["不會:bú-huì", "不會:bú-huì ， 我:wǒ 很:hěn 能:néng 吃:chī 辣:là"]),
       NPC("dad", "來:lái ， 乾杯:gān-bēi ！", "Come on — cheers!"),
       YOU("Say cheers!", ["乾杯:gān-bēi"]),
       NPC("mom", "再:zài 吃:chī 一點:yì-diǎn 啦:la", "Have some more!"),
       YOU("Say you're full, thank you", ["我:wǒ 吃飽:chī-bǎo 了:le ， 謝謝:xiè-xie",
                                         "我:wǒ 吃飽:chī-bǎo 了:le ， 謝謝:xiè-xie 阿姨:ā-yí"]),
   ])

RP("rp_questions", "Getting to know you", "u7", "questions",
   "After dinner, her parents want to know all about you.", [DAD, MOM], [
       NPC("dad", "你:nǐ 做:zuò 什麼:shén-me 工作:gōng-zuò ？", "What do you do for work?"),
       YOU("Say your job (e.g. 'I'm an engineer')", ["我:wǒ 是:shì 工程師:gōng-chéng-shī", "我:wǒ 在:zài 公司:gōng-sī 上班:shàng-bān"],
           accept=["我是*", "我在*"]),
       NPC("dad", "工作:gōng-zuò 忙:máng 不:bù 忙:máng ？", "Is work busy?"),
       YOU("Say it's okay", ["還好:hái-hǎo", "還好:hái-hǎo 啦:la", "很:hěn 忙:máng"]),
       NPC("mom", "你們:nǐ-men 怎麼:zěn-me 認識:rèn-shì 的:de ？", "How did you two meet?"),
       YOU("Tell her how you met", ["我們:wǒ-men 在:zài 網路:wǎng-lù 上:shàng 認識:rèn-shì 的:de", "我們:wǒ-men 是:shì 同事:tóng-shì",
                                    "朋友:péng-yǒu 介紹:jiè-shào 的:de"], accept=["我們*認識的"]),
       NPC("mom", "你:nǐ 家:jiā 有:yǒu 幾:jǐ 個:ge 人:rén ？", "How many people are in your family?"),
       YOU("Answer (e.g. 'four people')", ["我:wǒ 家:jiā 有:yǒu 四:sì 個:ge 人:rén"], accept=["*個人", "我家有*"]),
       NPC("dad", "你:nǐ 喜歡:xǐ-huān 台灣:tái-wān 嗎:ma ？", "Do you like Taiwan?"),
       YOU("Say you really like Taiwan", ["我:wǒ 很:hěn 喜歡:xǐ-huān 台灣:tái-wān"]),
       NPC("mom", "你:nǐ 中文:zhōng-wén 說:shuō 得:de 很:hěn 好:hǎo 耶:ye ！", "Your Chinese is really good!"),
       YOU("Be modest", ["哪裡:nǎ-lǐ 哪裡:nǎ-lǐ", "還:hái 在:zài 學:xué", "哪裡:nǎ-lǐ ， 我:wǒ 還:hái 在:zài 學:xué"]),
       NPC("dad", "以後:yǐ-hòu 要:yào 好好:hǎo-hǎo 照顧:zhào-gù 她:tā 喔:o", "Take good care of her, okay?",
           check=dict(q="What does her dad ask of you?", options=["Take good care of her", "Visit more often", "Learn more Chinese"], answer=0)),
       YOU("Promise you will", ["我:wǒ 會:huì 好好:hǎo-hǎo 照顧:zhào-gù 她:tā", "好:hǎo ， 我:wǒ 會:huì 的:de"]),
   ])

STAFF = dict(id="staff", name="Shop staff", emoji="🧑‍🍳", pitch=1.08)
RP("rp_boba", "Ordering bubble tea", "u8", "boba",
   "A busy bubble tea shop on a hot afternoon.", [STAFF], [
       NPC("staff", "你好:nǐ-hǎo ， 要:yào 喝:hē 什麼:shén-me ？", "Hi, what would you like to drink?"),
       YOU("Order a bubble tea", ["我:wǒ 要:yào 一:yì 杯:bēi 珍珠奶茶:zhēn-zhū-nǎi-chá", "一:yì 杯:bēi 珍珠奶茶:zhēn-zhū-nǎi-chá"],
           accept=["*珍珠奶茶*"]),
       NPC("staff", "大:dà 杯:bēi 還是:hái-shì 中:zhōng 杯:bēi ？", "Large or medium?"),
       YOU("Say large", ["大:dà 杯:bēi"], accept=["*杯"]),
       NPC("staff", "甜度:tián-dù 冰塊:bīng-kuài 呢:ne ？", "How sweet, and how much ice?"),
       YOU("Half sugar, less ice", ["半糖:bàn-táng 少冰:shǎo-bīng"], accept=["*糖*冰*"]),
       NPC("staff", "內用:nèi-yòng 還是:hái-shì 外帶:wài-dài ？", "For here or to go?"),
       YOU("To go", ["外帶:wài-dài"], accept=["外帶*", "內用*"]),
       NPC("staff", "好:hǎo ， 一共:yí-gòng 六十五:liù-shí-wǔ 塊:kuài", "Okay, that's 65 dollars.",
           check=dict(q="How much is it?", options=["NT$65", "NT$56", "NT$75"], answer=0)),
       YOU("Ask if you can use EasyCard", ["可以:kě-yǐ 用:yòng 悠遊卡:yōu-yóu-kǎ 嗎:ma ？"]),
       NPC("staff", "可以:kě-yǐ ， 請:qǐng 嗶:bì 這裡:zhè-lǐ", "Sure, tap here."),
       YOU("Say thank you", ["謝謝:xiè-xie"]),
   ])

VENDOR = dict(id="vendor", name="Stall owner", emoji="🧑‍🍳", pitch=0.9)
RP("rp_nightmarket", "Night market stall", "u8", "boba",
   "Shilin Night Market. The fried chicken stall has a queue — your turn.", [VENDOR], [
       NPC("vendor", "帥哥:shuài-gē ， 要:yào 什麼:shén-me ？", "Hey handsome, what'll it be?"),
       YOU("Order a fried chicken cutlet", ["我:wǒ 要:yào 一:yí 個:ge 雞排:jī-pái", "一:yí 個:ge 雞排:jī-pái"], accept=["*雞排*"]),
       NPC("vendor", "要:yào 不:bú 要:yào 辣:là ？", "Spicy or not?"),
       YOU("Say not spicy (or a little)", ["不要:bú-yào 辣:là", "小:xiǎo 辣:là"]),
       NPC("vendor", "要:yào 切:qiē 嗎:ma ？", "Want it cut?"),
       YOU("Say yes", ["要:yào", "好:hǎo", "要:yào ， 謝謝:xiè-xie"]),
       NPC("vendor", "八十:bā-shí 塊:kuài", "80 dollars.", check=dict(q="How much?", options=["NT$80", "NT$18", "NT$800"], answer=0)),
       YOU("Say okay, here you go", ["好:hǎo ， 給:gěi 你:nǐ"]),
       NPC("vendor", "謝謝:xiè-xie ， 小心:xiǎo-xīn 燙:tàng 喔:o", "Thanks — careful, it's hot!"),
   ])

WAITER = dict(id="waiter", name="Waiter", emoji="🙋‍♀️", pitch=1.1)
RP("rp_restaurant", "At a restaurant", "u8", "dinner",
   "A beef noodle place near the MRT. You walk in with her.", [WAITER], [
       NPC("waiter", "歡迎光臨:huān-yíng-guāng-lín ， 幾:jǐ 位:wèi ？", "Welcome! How many people?"),
       YOU("Say two people", ["兩:liǎng 位:wèi"], accept=["*位"]),
       NPC("waiter", "這邊:zhè-biān 請:qǐng 。 請問:qǐng-wèn 要:yào 點:diǎn 什麼:shén-me ？", "This way, please. What would you like to order?"),
       YOU("Order beef noodle soup", ["我:wǒ 要:yào 牛肉麵:niú-ròu-miàn", "一:yì 碗:wǎn 牛肉麵:niú-ròu-miàn"], accept=["*牛肉麵*", "我要*"]),
       NPC("waiter", "需要:xū-yào 飲料:yǐn-liào 嗎:ma ？", "Would you like a drink?"),
       YOU("Say no, thanks", ["不用:bú-yòng ， 謝謝:xiè-xie"]),
       YOU("(After eating) Ask for the bill", ["買單:mǎi-dān", "不好意思:bù-hǎo-yì-si ， 買單:mǎi-dān"], accept=["*買單*", "*結帳*"]),
       NPC("waiter", "好:hǎo 的:de ， 一共:yí-gòng 三百:sān-bǎi 五十:wǔ-shí 塊:kuài", "Sure, 350 dollars altogether.",
           check=dict(q="How much is the bill?", options=["NT$350", "NT$530", "NT$305"], answer=0)),
       YOU("Ask if you can pay by card", ["可以:kě-yǐ 刷卡:shuā-kǎ 嗎:ma ？"]),
       NPC("waiter", "可以:kě-yǐ ， 請:qǐng 到:dào 櫃檯:guì-tái 結帳:jié-zhàng", "Yes — please pay at the counter."),
   ])

DRIVER = dict(id="driver", name="Taxi driver", emoji="🚕", pitch=0.84)
RP("rp_taxi", "Taking a taxi", "u9", "mrt",
   "You flag down a yellow taxi outside Taipei Main Station.", [DRIVER], [
       NPC("driver", "你好:nǐ-hǎo ， 去:qù 哪裡:nǎ-lǐ ？", "Hello, where to?"),
       YOU("Ask to go to Taipei 101", ["請:qǐng 到:dào 台北:tái-běi 一零一:yī-líng-yī"], accept=["請到*", "*一零一*", "*101*"]),
       NPC("driver", "好:hǎo 。 你:nǐ 是:shì 哪裡:nǎ-lǐ 人:rén 啊:a ？", "Okay. Where are you from?"),
       YOU("Say where you're from", ["我:wǒ 是:shì 印度:yìn-dù 人:rén"], accept=["我是*人"]),
       NPC("driver", "來:lái 台灣:tái-wān 玩:wán 嗎:ma ？", "Here on holiday?"),
       YOU("Say you're visiting your girlfriend's family", ["我:wǒ 來:lái 看:kàn 女朋友:nǚ-péng-yǒu 的:de 家人:jiā-rén"],
           accept=["*女朋友*"]),
       NPC("driver", "到:dào 了:le ， 一共:yí-gòng 兩百:liǎng-bǎi 塊:kuài", "Here we are — 200 dollars.",
           check=dict(q="How much is the fare?", options=["NT$200", "NT$100", "NT$250"], answer=0)),
       YOU("Ask if you can pay by card", ["可以:kě-yǐ 刷卡:shuā-kǎ 嗎:ma ？"]),
       NPC("driver", "不好意思:bù-hǎo-yì-si ， 只:zhǐ 收:shōu 現金:xiàn-jīn", "Sorry, cash only.",
           check=dict(q="Can you pay by card?", options=["No — cash only", "Yes", "Only EasyCard"], answer=0)),
       YOU("Say okay, here you go", ["好:hǎo ， 給:gěi 你:nǐ"]),
       NPC("driver", "謝謝:xiè-xie ， 掰掰:bāi-bāi", "Thanks, bye-bye!"),
   ])

LOCAL = dict(id="local", name="Friendly local", emoji="👵", pitch=1.15)
RP("rp_directions", "Asking the way", "u9", "mrt",
   "You're lost near Ximending and need the MRT.", [LOCAL], [
       YOU("Get her attention and ask where the MRT station is",
           ["不好意思:bù-hǎo-yì-si ， 請問:qǐng-wèn 捷運站:jié-yùn-zhàn 在:zài 哪裡:nǎ-lǐ ？",
            "請問:qǐng-wèn 捷運站:jié-yùn-zhàn 在:zài 哪裡:nǎ-lǐ ？"], accept=["*捷運站在哪裡*"]),
       NPC("local", "直走:zhí-zǒu ， 然後:rán-hòu 右轉:yòu-zhuǎn", "Go straight, then turn right.",
           check=dict(q="Which way?", options=["Straight, then right", "Straight, then left", "Turn right, then left"], answer=0)),
       YOU("Ask if it's far", ["很:hěn 遠:yuǎn 嗎:ma ？", "遠:yuǎn 不:bù 遠:yuǎn ？"], accept=["*遠*"]),
       NPC("local", "不:bù 遠:yuǎn ， 走路:zǒu-lù 五:wǔ 分鐘:fēn-zhōng", "Not far — five minutes on foot.",
           check=dict(q="How far is it?", options=["5 minutes' walk", "15 minutes' walk", "5 minutes by taxi"], answer=0)),
       YOU("Thank her", ["謝謝:xiè-xie", "好:hǎo ， 謝謝:xiè-xie"]),
       NPC("local", "不客氣:bú-kè-qì", "You're welcome!"),
   ])

DESK = dict(id="desk", name="Front desk", emoji="🛎️", pitch=1.1)
RP("rp_hotel", "Hotel check-in", "u9", "mrt",
   "You arrive at your hotel in Da'an with your bags.", [DESK], [
       NPC("desk", "您好:nín-hǎo ， 歡迎光臨:huān-yíng-guāng-lín 。 請問:qǐng-wèn 有:yǒu 訂房:dìng-fáng 嗎:ma ？",
           "Hello and welcome. Do you have a reservation?"),
       YOU("Say yes, you have a booking", ["有:yǒu ， 我:wǒ 有:yǒu 訂房:dìng-fáng", "有:yǒu"]),
       NPC("desk", "請:qǐng 給:gěi 我:wǒ 您:nín 的:de 護照:hù-zhào", "Your passport, please."),
       YOU("Say okay, here it is", ["好:hǎo ， 給:gěi 你:nǐ", "好:hǎo 的:de"]),
       NPC("desk", "早餐:zǎo-cān 在:zài 二:èr 樓:lóu ， 七:qī 點:diǎn 到:dào 十:shí 點:diǎn", "Breakfast is on the 2nd floor, 7 to 10.",
           check=dict(q="When is breakfast?", options=["7 to 10", "7 to 11", "10 to 2"], answer=0)),
       YOU("Ask for the Wi-Fi password", ["Wi-Fi:Wi-Fi 密碼:mì-mǎ 是:shì 什麼:shén-me ？"], accept=["*密碼*"]),
       NPC("desk", "密碼:mì-mǎ 在:zài 房卡:fáng-kǎ 上面:shàng-miàn", "The password is on your key card."),
       YOU("Say thank you", ["謝謝:xiè-xie", "好:hǎo ， 謝謝:xiè-xie"]),
   ])

CLERK = dict(id="clerk", name="Cashier", emoji="🧑‍💼", pitch=1.0)
RP("rp_seven", "7-Eleven checkout", "u10", "store",
   "You bring a lunch box to the counter at 7-Eleven.", [CLERK], [
       NPC("clerk", "歡迎光臨:huān-yíng-guāng-lín ！", "Welcome!"),
       NPC("clerk", "便當:biàn-dāng 要:yào 加熱:jiā-rè 嗎:ma ？", "Want the lunch box heated up?",
           check=dict(q="What is the cashier asking?", options=["Heat up the lunch box?", "Need a bag?", "Pay by card?"], answer=0)),
       YOU("Say yes, please", ["好:hǎo ， 麻煩:má-fán 你:nǐ", "要:yào ， 謝謝:xiè-xie", "好:hǎo ， 謝謝:xiè-xie"]),
       NPC("clerk", "要:yào 袋子:dài-zi 嗎:ma ？", "Do you need a bag?"),
       YOU("Say no, thanks", ["不用:bú-yòng ， 謝謝:xiè-xie"]),
       NPC("clerk", "有:yǒu 載具:zài-jù 嗎:ma ？", "Do you have an e-receipt carrier?"),
       YOU("Say no", ["沒有:méi-yǒu", "沒有:méi-yǒu ， 謝謝:xiè-xie"]),
       NPC("clerk", "一共:yí-gòng 八十九:bā-shí-jiǔ 塊:kuài", "89 dollars altogether.",
           check=dict(q="How much is it?", options=["NT$89", "NT$98", "NT$69"], answer=0)),
       YOU("Ask if you can pay by card", ["可以:kě-yǐ 刷卡:shuā-kǎ 嗎:ma ？"]),
       NPC("clerk", "可以:kě-yǐ 。 好:hǎo 了:le ， 謝謝:xiè-xie", "Sure. All done — thank you!"),
       YOU("Say thanks, bye", ["謝謝:xiè-xie ， 掰掰:bāi-bāi", "謝謝:xiè-xie"]),
   ])

COUSIN = dict(id="cousin", name="Her cousin", emoji="🧑", pitch=1.05)
RP("rp_cousin", "Chatting with her cousin", "u11", "chat",
   "At a family gathering, her younger cousin comes over to chat.", [COUSIN], [
       NPC("cousin", "嗨:hāi ！ 我:wǒ 是:shì 她:tā 的:de 表妹:biǎo-mèi", "Hi! I'm her cousin."),
       YOU("Say nice to meet you", ["很:hěn 高興:gāo-xìng 認識:rèn-shì 你:nǐ", "你好:nǐ-hǎo ， 很:hěn 高興:gāo-xìng 認識:rèn-shì 你:nǐ"]),
       NPC("cousin", "你:nǐ 來:lái 台灣:tái-wān 多久:duō-jiǔ 了:le ？", "How long have you been in Taiwan?"),
       YOU("Say how long (e.g. 'one week')", ["一:yí 個:ge 星期:xīng-qí"], accept=["*星期*", "*天*", "*個月*", "*禮拜*"]),
       NPC("cousin", "你:nǐ 最:zuì 喜歡:xǐ-huān 什麼:shén-me 台灣:tái-wān 菜:cài ？", "What's your favourite Taiwanese food?"),
       YOU("Say what you like (e.g. soup dumplings)", ["我:wǒ 喜歡:xǐ-huān 小籠包:xiǎo-lóng-bāo", "我:wǒ 喜歡:xǐ-huān 牛肉麵:niú-ròu-miàn"],
           accept=["*喜歡*"]),
       NPC("cousin", "週末:zhōu-mò 要:yào 不:bú 要:yào 一起:yì-qǐ 去:qù 唱歌:chàng-gē ？", "Want to go to karaoke together this weekend?",
           check=dict(q="What is she inviting you to?", options=["Karaoke this weekend", "Dinner tomorrow", "Hiking on Saturday"], answer=0)),
       YOU("Say sure!", ["好:hǎo 啊:a", "好:hǎo 啊:a ， 我們:wǒ-men 一起:yì-qǐ 去:qù"]),
       NPC("cousin", "太:tài 好:hǎo 了:le ！ 我們:wǒ-men 加:jiā LINE:LINE 吧:ba", "Great! Let's add each other on LINE."),
       YOU("Say okay", ["好:hǎo", "好:hǎo 啊:a"]),
   ])

GRANDMA = dict(id="grandma", name="Her grandma · 奶奶", emoji="👵", pitch=1.2)
RP("rp_newyear", "New Year's Eve with her family", "u13", "newyear",
   "31 December. Her family is having dinner before the Taipei 101 fireworks.", [DAD, MOM, GRANDMA], [
       NPC("dad", "今天:jīn-tiān 晚上:wǎn-shàng 要:yào 不:bú 要:yào 去:qù 看:kàn 煙火:yān-huǒ ？", "Want to go and see the fireworks tonight?"),
       YOU("Say sure!", ["好:hǎo 啊:a", "好:hǎo 啊:a ， 我們:wǒ-men 一起:yì-qǐ 去:qù"]),
       NPC("mom", "外面:wài-miàn 很:hěn 冷:lěng ， 多:duō 穿:chuān 一點:yì-diǎn 喔:o", "It's cold out — wrap up warm!",
           check=dict(q="What does her mom tell you?", options=["Wear warmer clothes", "Eat more", "Come home early"], answer=0)),
       YOU("Say okay, thanks auntie", ["好:hǎo ， 謝謝:xiè-xie 阿姨:ā-yí", "好:hǎo ， 謝謝:xiè-xie"]),
       NPC("dad", "五:wǔ ， 四:sì ， 三:sān ， 二:èr ， 一:yī ！ 新年:xīn-nián 快樂:kuài-lè ！", "Five, four, three, two, one! Happy New Year!"),
       YOU("Wish everyone a Happy New Year", ["新年:xīn-nián 快樂:kuài-lè"], accept=["*新年快樂*"]),
       NPC("grandma", "新年:xīn-nián 快樂:kuài-lè ！ 身體:shēn-tǐ 健康:jiàn-kāng ！", "Happy New Year! Good health to you!"),
       YOU("Wish grandma good health back", ["祝:zhù 您:nín 身體:shēn-tǐ 健康:jiàn-kāng", "奶奶:nǎi-nai 身體:shēn-tǐ 健康:jiàn-kāng"],
           accept=["*身體健康*"]),
       NPC("grandma", "過年:guò-nián 要:yào 回來:huí-lái 嗎:ma ？", "Will you come back for Lunar New Year?",
           check=dict(q="What is grandma asking?", options=["Will you come back for Lunar New Year?", "Did you like the fireworks?", "Are you hungry?"], answer=0)),
       YOU("Say you'll try", ["我:wǒ 會:huì 試試看:shì-shì-kàn", "好:hǎo 啊:a"]),
       NPC("dad", "哈哈:hā-hā ， 明年:míng-nián 見:jiàn ！", "Ha ha — see you next year!"),
       YOU("Say see you next year!", ["明年:míng-nián 見:jiàn"]),
   ])

PHARM = dict(id="pharm", name="Pharmacist", emoji="🧑‍⚕️", pitch=1.0)
RP("rp_pharmacy", "At the pharmacy", "u14", "help",
   "You woke up with a headache and walk into a pharmacy.", [PHARM], [
       NPC("pharm", "你好:nǐ-hǎo ， 哪裡:nǎ-lǐ 不:bù 舒服:shū-fú ？", "Hello — what's bothering you?"),
       YOU("Say you have a headache", ["我:wǒ 頭痛:tóu-tòng", "我:wǒ 頭:tóu 很:hěn 痛:tòng"], accept=["*頭痛*", "*頭*痛*"]),
       NPC("pharm", "有:yǒu 發燒:fā-shāo 嗎:ma ？", "Do you have a fever?"),
       YOU("Say no", ["沒有:méi-yǒu"]),
       NPC("pharm", "這:zhè 個:ge 藥:yào 一:yì 天:tiān 吃:chī 三:sān 次:cì ， 飯:fàn 後:hòu 吃:chī",
           "Take this three times a day, after meals.",
           check=dict(q="How should you take it?", options=["3 times a day, after meals", "Once a day, before bed", "3 times a day, before meals"], answer=0)),
       YOU("Say okay, thank you", ["好:hǎo ， 謝謝:xiè-xie"]),
       NPC("pharm", "多:duō 喝:hē 水:shuǐ ， 多:duō 休息:xiū-xí", "Drink lots of water and rest."),
       YOU("Thank them", ["謝謝:xiè-xie", "謝謝:xiè-xie ， 再見:zài-jiàn"]),
   ])

# ================================================================ Culture
CULTURE = [
    ("🙋", "What to call her parents", "Call her dad 叔叔 (shúshu) and her mom 阿姨 (āyí). Greet them first as you walk in: 叔叔好、阿姨好. 伯父 / 伯母 is a more formal choice."),
    ("🎁", "Bring a gift", "Fruit boxes, good tea, pastries or a treat from your home country all work well. Give and receive with both hands, and say 這是一點小心意."),
    ("⏰", "Gifts to avoid", "No clocks (送鐘 sounds like 送終, 'seeing someone off to death'). No umbrellas or pears for a partner (傘 sounds like 散 and 梨 like 離 — both mean separating). Avoid knives and scissors too."),
    ("4️⃣", "Lucky and unlucky numbers", "4 (四 sì) sounds like death (死 sǐ), so avoid it in gifts and money. 8 (八 bā) sounds like 發 'prosper' and is lucky. 6 means 'smooth' and 9 'long-lasting'."),
    ("👟", "Shoes off", "Take your shoes off at the door of a home. You'll usually be offered slippers (拖鞋)."),
    ("🥢", "Chopstick manners", "Never stand chopsticks upright in rice — it looks like incense at a funeral. Don't point with them or drum them. Rest them across your bowl or on the holder."),
    ("🍽️", "At the table", "Let the elders start first. When they put food in your bowl, it's affection: try it and say 好吃！ Say 我吃飽了 when you're done, or they'll keep feeding you."),
    ("🍻", "Toasting", "Say 乾杯 (cheers). When you clink glasses with an elder, hold yours a little lower than theirs. 隨意 means 'just sip, no need to finish'."),
    ("🍵", "Pour for others", "Fill other people's cups (elders first) before your own."),
    ("🧽", "Offer to help", "After the meal, offer: 我來幫忙 (let me help). They'll probably refuse — offering is what counts."),
    ("🎆", "New Year's Eve in Taipei", "Your trip covers 31 December. Taipei 101 puts on fireworks at midnight and the crowds are enormous — go early, or watch from wherever her family likes to go. 元旦 (1 January) is a public holiday."),
    ("🧥", "Winter in Taipei", "Late December and early January are usually around 13–19°C and damp, often with drizzle. Homes rarely have heating, so bring layers and a compact umbrella."),
    ("🏮", "Lunar New Year is the big one", "Lunar New Year 2027 falls on 6 February, with the family dinner (年夜飯) on the 5th. Her family may ask whether you'll come back for it: 過年要回來嗎？"),
    ("🧧", "Red envelopes (紅包)", "At Lunar New Year and weddings, money goes in a red envelope. Use new bills and even amounts without a 4. Never use a white envelope — white is for funerals."),
    ("🙇", "Be modest", "When someone compliments you, deflect it: 哪裡哪裡 or 還好啦. Bragging comes across badly; modesty comes across well."),
    ("🗣️", "Taiwanese (台語)", "Many grandparents speak Taiwanese Hokkien as well as Mandarin. A word or two of it (see Taiwanese words) gets big smiles."),
    ("💑", "Affection in front of family", "Keep hugging and kissing for when you're alone. Holding hands is fine."),
    ("🗳️", "Topics to let them lead", "Politics (elections, China–Taiwan relations) can be sensitive in any family. Let her parents bring it up, and follow her lead."),
    ("🚇", "MRT rules", "No eating, drinking or gum anywhere past the MRT gates — even water — and you can be fined. Leave the dark-blue priority seats (博愛座) free."),
    ("🏪", "Convenience stores", "7-Eleven and FamilyMart sell hot meals, top up your EasyCard, pay bills and print. You'll hear 歡迎光臨 every time the door opens."),
    ("🗑️", "Garbage trucks play music", "Rubbish trucks play a tune (often Für Elise), and people carry their bags out to meet them. Recycling is sorted separately."),
    ("🛵", "Scooters everywhere", "Watch for scooters when you cross, even on green. Look both ways in alleys."),
]

# ================================================================ Taiwanese (Hokkien) — no audio
HOKKIEN = [
    ("呷飽未？", "Tsia̍h-pá buē?", "Jiah-pa bway?", "Have you eaten? (a greeting)", "Older people say this instead of 'hello'."),
    ("食飽矣", "Tsia̍h-pá--ah", "Jiah-pa ah", "I've eaten (reply)", "The answer to 呷飽未？"),
    ("多謝", "To-siā", "Doh-sya", "thank you", ""),
    ("歹勢", "Pháinn-sè", "Pie-seh", "sorry / excuse me", "Used all the time, even mixed into Mandarin."),
    ("好食", "Hó-tsia̍h", "Ho-jiah", "delicious", "Say it at dinner — grandma will love it."),
    ("真好食", "Tsin hó-tsia̍h", "Jin ho-jiah", "really delicious", ""),
    ("阿公", "A-kong", "Ah-gong", "grandpa", ""),
    ("阿嬤", "A-má", "Ah-mah", "grandma", ""),
    ("你好", "Lí hó", "Lee ho", "hello", ""),
    ("真媠", "Tsin suí", "Jin swee", "so pretty", "A sweet compliment."),
    ("新年快樂", "Sin-nî khuài-lo̍k", "Sin-nee kwai-lok", "Happy New Year", ""),
    ("恭喜發財", "Kiong-hí huat-tsâi", "Kyong-hee hwat-chai", "wishing you prosperity", ""),
    ("聽無", "Thiann-bô", "Tyah-bo", "I don't understand (what I hear)", "Handy when someone switches to Taiwanese."),
]

# ================================================================ Sounds guide
TONES = [
    ("媽", "mā", 1, "high and flat", "Hold a steady high note, like singing 'laaa'."),
    ("麻", "má", 2, "rising", "Rise like a question: 'what?'"),
    ("馬", "mǎ", 3, "low", "Low and creaky. In Taiwan it often stays low, without the rise at the end."),
    ("罵", "mà", 4, "falling", "Drop sharply, like a firm 'No!'"),
    ("嗎", "ma", 5, "neutral", "Short and light, no effort."),
]
TONE_SETS = [
    ("The four tones", "媽 麻 馬 罵", ["媽:mā", "麻:má", "馬:mǎ", "罵:mà"]),
    ("ba", "八 拔 把 爸", ["八:bā", "拔:bá", "把:bǎ", "爸:bà"]),
    ("yi", "衣 姨 椅 意", ["衣:yī", "姨:yí", "椅:yǐ", "意:yì"]),
    ("tang", "湯 糖 躺 燙", ["湯:tāng", "糖:táng", "躺:tǎng", "燙:tàng"]),
]
SANDHI = [
    ("Two 3rd tones", "The first becomes a 2nd tone.", [("你好", "nǐ hǎo", "ní hǎo"), ("很好", "hěn hǎo", "hén hǎo"), ("哪裡", "nǎlǐ", "nálǐ")]),
    ("不 bù before a 4th tone", "不 becomes bú. Lessons already write it that way.", [("不是", "bù shì", "bú shì"), ("不要", "bù yào", "bú yào")]),
    ("一 yī changes too", "yí before a 4th tone, yì before the others. Lessons write it the way it's said.", [("一個", "yī ge", "yí ge"), ("一杯", "yī bēi", "yì bēi")]),
]
SOUNDS = [
    ("b d g  vs  p t k", "b, d, g have no puff of air; p, t, k have a strong puff. Hold a tissue in front of your mouth to check.",
     ["爸:bà", "怕:pà", "大:dà", "他:tā", "哥:gē", "可:kě"]),
    ("j  q  x", "Tongue tip behind your lower teeth, smile slightly: j ≈ 'jee', q ≈ 'chee', x ≈ 'shee'.",
     ["雞:jī", "七:qī", "西:xī"]),
    ("zh  ch  sh  r", "Curl your tongue back. Many Taiwanese relax these into z, c, s — so 是 shì often sounds like sì.",
     ["知:zhī", "吃:chī", "師:shī", "日:rì"]),
    ("z  c  s", "z is like the 'ds' in kids, c like the 'ts' in cats, s as in English.",
     ["字:zì", "次:cì", "四:sì"]),
    ("ü (yu)", "Say 'ee', then round your lips without moving your tongue.",
     ["魚:yú", "女:nǚ", "去:qù", "綠:lǜ"]),
    ("e", "Like 'uh' from the back of the throat — not 'eh'.",
     ["餓:è", "喝:hē", "車:chē"]),
    ("-ian", "Sounds like 'yen', not 'yan'.",
     ["天:tiān", "錢:qián", "點:diǎn"]),
    ("h", "Breathier and raspier than English h, a little like 'loch'.",
     ["好:hǎo", "喝:hē", "還:hái"]),
]
TAIWAN_ACCENT = [
    "zh, ch, sh often soften to z, c, s: 是 shì → sì, 吃 chī → cī.",
    "Almost no 'er' sound at the end of words: Taiwan says 這裡 and 一點, not 這兒 and 一點兒.",
    "Fewer neutral tones: 朋友 péngyǒu, 喜歡 xǐhuān, 認識 rènshì keep their full tones.",
    "這個 / 那個 are often said zhèi ge / nèi ge.",
    "Sentence-end sounds make speech friendly: 啦 la, 喔 o, 耶 ye, 嘛 ma.",
    "Some words differ from mainland Chinese: 星期 is xīngqí, and 垃圾 (garbage) is lèsè.",
]
FUNNY_PAIRS = [
    ("請問", "qǐngwèn", "excuse me, may I ask", "親吻", "qīnwěn", "kiss"),
    ("睡覺", "shuìjiào", "sleep", "水餃", "shuǐjiǎo", "boiled dumplings"),
    ("買", "mǎi", "buy", "賣", "mài", "sell"),
    ("湯", "tāng", "soup", "糖", "táng", "sugar"),
    ("熊貓", "xióngmāo", "panda", "胸毛", "xiōngmáo", "chest hair"),
    ("媽", "mā", "mom", "馬", "mǎ", "horse"),
]
