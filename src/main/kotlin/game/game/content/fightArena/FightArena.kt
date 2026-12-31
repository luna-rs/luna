package game.content.fightArena

import api.predef.ext.*
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Fight Arena's revision-377 arenaquest stages, including the optional General Khazard ending.
 *
 * @author lare96
 */
object FightArena {
    const val JOURNAL = 7358
    const val STARTED = 1
    const val ARMOURED = 2
    const val THIRSTY = 3
    const val KEYS_GIVEN = 5
    const val RESCUED = 6
    const val OGRE_DEAD = 8
    const val JAILED = 9
    const val SCORPION_DEAD = 10
    const val BOUNCER_DEAD = 11
    const val FREE = 12
    const val GENERAL_DEAD = 13
    const val COMPLETE = 14
    const val VICTORIOUS = 15

    const val LADY = 264
    const val GUARD = 254
    const val BARMAN = 259
    const val JEREMY = 265
    const val SON = 266
    const val JUSTIN = 267
    const val HENGRAD = 263
    const val OGRE = 270
    const val SCORPION = 271
    const val BOUNCER = 269
    const val GENERAL = 258
    const val HELMET = 74
    const val ARMOUR = 75
    const val KEYS = 76
    const val BREW = 77
    const val CHEST = 75
    const val OPEN_CHEST = 76
    const val CELL = 80

    private val progress = QuestProgress(PersistentVarp.FIGHT_ARENA, COMPLETE, 2, lastStage = VICTORIOUS)

    fun stage(player: Player) = progress.stage(player)

    fun completed(player: Player) = stage(player) >= COMPLETE

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun reward(player: Player) {
        val ending = stage(player)
        if (ending != FREE && ending != GENERAL_DEAD) return
        val coins = Item(995, 1000)
        if (!player.inventory.hasSpaceFor(coins)) {
            player.sendMessage("Make room for 1,000 coins and speak to Lady Servil again.")
            return
        }
        if (!progress.complete(player, ending)) return
        if (ending == GENERAL_DEAD) progress.advance(player, VICTORIOUS)
        player.inventory.add(coins)
        player.skill(Skill.ATTACK).addExperience(12_175.0)
        player.skill(Skill.THIEVING).addExperience(2_175.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nFight Arena Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, coins.id))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("12175 Attack XP", 12151)
                plr.sendText("2175 Thieving XP", 12152)
                plr.sendText("1,000 Coins", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE, VICTORIOUS -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                0 -> {
                    append("@dbl@I can start this quest by speaking to @dre@Lady Servil@dbl@ just|@dre@North-West@dbl@ of the @dre@Khazard Port.||")
                    append("@dbl@I must be able to defeat a @dre@level 137@dbl@ enemy@dbl@.")
                }
                STARTED -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@dbl@I should go to the @dre@Fight Arena@dbl@ and try to find her family.")
                }
                ARMOURED -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@dbl@Luckily I found some @dre@Khazard armour@dbl@ in a chest in a|@dbl@building on the north-east edge of the town.")
                }
                THIRSTY -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@dbl@One of the guards told me that he really likes @dre@Khali Brew@dbl@.")
                }
                KEYS_GIVEN -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@dbl@Now I've got the keys I should try to rescue @dre@Lady Servil's|@dre@family@dbl@.")
                }
                RESCUED -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@dbl@I need to protect @dre@Jeremy and his father@dbl@ from a huge|@dre@Ogre.")
                }
                OGRE_DEAD -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil.||")
                    append("@dbl@I should talk to @dre@Jeremy@dbl@ in the @dre@Fight Arena@dbl@!")
                }
                JAILED -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@dbl@I'm going to have to fight in the Arena!")
                }
                SCORPION_DEAD -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@str@I was led to the Fight Arena and forced to fight a collossal|@str@Scorpion.||")
                    append("@dbl@After I'd defeated the Scorpion, @dre@General Khazard@dbl@ ordered|@dbl@me to fight his pet, @dre@Bouncer@dbl@.")
                }
                BOUNCER_DEAD -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@str@I was led to the Fight Arena and forced to fight a collossal|@str@Scorpion.||")
                    append("@str@I defeated a giant Scorpion and a monstrous dog in the|@str@Fight Arena.||")
                    append("@dre@General Khazard@dbl@ agreed to release the @dre@Servils@dbl@, but he|@dbl@wants to kill me himself! I can stay to fight him, or I can run|")
                    append("@dbl@away.")
                }
                FREE -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@str@I was led to the Fight Arena and forced to fight a collossal|@str@Scorpion.||")
                    append("@str@I defeated a giant Scorpion and a monstrous dog in the|@str@Fight Arena.||")
                    append("@dre@General Khazard@dbl@ agreed to release the Servils. He|@dbl@challenged me to fight him, but I ran away.|")
                    append("@dbl@I should go and tell @dre@Lady Servil@dbl@ the good news.")
                }
                GENERAL_DEAD -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@str@I was led to the Fight Arena and forced to fight a collossal|@str@Scorpion.||")
                    append("@str@I defeated a giant Scorpion and a monstrous dog in the|@str@Fight Arena.||")
                    append("@str@General Khazard released the Servils, but he was so angry|@str@that I'd killed his pet that he came to fight me himself.||")
                    append("@str@General Khazard was a tough foe, but I eventually killed|@str@him.|")
                    append("@dbl@Now I should go and tell @dre@Lady Servil@dbl@ the good news.")
                }
                COMPLETE -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@str@I was led to the Fight Arena and forced to fight a collossal|@str@Scorpion.||")
                    append("@str@I defeated a giant Scorpion and a monstrous dog in the|@str@Fight Arena.||")
                    append("@str@General Khazard agreed to release the Servils. He|@str@challenged me to fight him, but I ran away.||")
                    append("@str@I then returned to Lady Servil and she thanked me for|@str@saving her family.||")
                    append("@red@QUEST COMPLETE!")
                }
                VICTORIOUS -> {
                    append("@str@I encountered a distraught Lady Servil who said that her|@str@son and husband have been kidnapped by the evil General|")
                    append("@str@Khazard, and are being forced to fight in his Fight Arena.||")
                    append("@str@I headed to the Arena to try and find Lady Servil's son and|@str@husband, but the guards wouldn't let me into the building.||")
                    append("@str@Luckily I found some Khazard armour in a chest in a|@str@building on the north-east edge of the town. I used it to|")
                    append("@str@disguise myself as a guard so I could look around.||")
                    append("@str@After plying one of the guards with some Khali Brew I was|@str@able to steal his keys.||")
                    append("@str@Jeremy told me that his father had been taken to fight in|@str@the Fight Arena. We went to the arena to save him.||")
                    append("@str@I had to fight a large Ogre to stop it killing Sir Servil. When|@str@I'd defeated it, General Khazard had me locked up.||")
                    append("@str@I was led to the Fight Arena and forced to fight a collossal|@str@Scorpion.||")
                    append("@str@I defeated a giant Scorpion and a monstrous dog in the|@str@Fight Arena.||")
                    append("@str@General Khazard released the Servils, but he was so angry|@str@that I'd killed his pet that he came to fight me himself.||")
                    append("@str@General Khazard was a tough foe, but I eventually killed|@str@him.||")
                    append("@str@I then returned to Lady Servil and she thanked me for|@str@saving her family.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface("Fight Arena")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
