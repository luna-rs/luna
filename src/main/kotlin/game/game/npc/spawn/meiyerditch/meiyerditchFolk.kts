package game.npc.spawn.meiyerditch

import api.predef.*
import game.npc.spawn.Townsfolk
import io.luna.util.parser.impl.ImportedNpcs

/*
 * The ghetto of Meiyerditch and the arena of Ver Sinhaza beside it.
 *
 * TODO In Old School RuneScape the Vyrewatch over Meiyerditch come down to somebody they notice and ask for a tithe of
 *  blood. That belongs to Darkness of Hallowvale.
 */
Townsfolk.talk((3780..3793) + (3797..3808),
    "Keep your head down and your collar up. That's the only advice I've got.",
    "Got anything to eat? No? Then stop smiling at me.",
    "They took my brother for the mines last week. We don't talk about it.",
    "You've got good colour in your cheeks. Hide it, or they'll have it.",
    "Don't look up. When you look up, they look down.",
    "The floors upstairs are rotten. Don't say that nobody warned you.",
    "There's no way out, so don't ask. And if there was, I wouldn't say it aloud.",
    "I dreamt of the sun again. It was warm.")
Townsfolk.talk(3809..3818,
    "Mum says I'm not to talk to anybody with a sword.",
    "I can hide so well that even the Vyrewatch can't find me!",
    "Are you from outside? Is it true that the grass is green there?",
    "I'm not scared of them. Well, only at night. It's always night.")
Townsfolk.talk((3717..3719) + (3729..3732) + (3748..3755),
    "Move along, cattle.",
    "I can hear your heart from up here. It is racing.",
    "You look healthy. How careless of you.")
Townsfolk.talk(listOf(3692, 3693, 3694, 3695, 8326, 8327),
    "So thirsty...",
    "One little sip. You would hardly miss it.",
    "Lord Drakan promised me wings. Soon, he said.")
Townsfolk.talk(listOf(8328, 8329, 8330, 8331),
    "They march us here to watch the show. We are the lucky ones, we only have to watch.",
    "Clap when they clap. Trust me.")
Townsfolk.talk(listOf(8308, 8309, 8310),
    "We fight for coin, not for the crowd. The crowd is just louder.",
    "Nobody has walked out of that theatre yet. I'll be the first.")
Townsfolk.talk(listOf(8332, 8333, 8334, 8335),
    "Do not touch the velvet, mortal.",
    "The theatre has been dreadfully dull this century.",
    "What a charming little snack. Oh, are you here for the performance?")

Townsfolk.talk(mapOf(
    3772 to "I was young when I came here. That was a long time ago, or it feels like one.",
    3779 to "Clothes, friend, for people who don't want to be noticed. The last bundle is gone, though. Ask me another day.",
    8206 to "I guard the way in. The way out is somebody else's job, and he's never busy.",
    8212 to "Step up, step up! Glory awaits. Healers do not.",
    8251 to "The bank is for guests of the theatre. Behave and you may use it.",
    8325 to "You are not from here. Neither am I. Let us leave it at that."))

for (cat in listOf(3831, 3832)) npc1(ImportedNpcs.npc(cat)) { plr.sendMessage("The cat hisses and arches its back.") }
