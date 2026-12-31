package game.content.legendsQuest

import api.quest.QuestProgress
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter

/**
 * The saved Legends' Quest stages and the corresponding entries in the revision 377 journal.
 *
 * @author lare96
 */
object LegendsQuest {
    const val JOURNAL_BUTTON = 7366
    const val NOT_STARTED = 0
    const val STARTED = 1
    const val MAPPED_JUNGLE = 2
    const val RECEIVED_BULLROARER = 3
    const val SWUNG_BULLROARER = 4
    const val AGREED_TO_RESCUE = 5
    const val FOUND_CAVES = 6
    const val SPOKE_TO_UNGADULU = 7
    const val LEARNED_ABOUT_WATER = 8
    const val FILLED_BOWL = 10
    const val SUMMONED_FIRST_DEMON = 11
    const val DEFEATED_FIRST_DEMON = 12
    const val GERMINATED_SEEDS = 13
    const val FOUND_DRY_POOL = 14
    const val LEARNED_ABOUT_SOURCE = 15
    const val ENTERED_LOWER_CAVE = 16
    const val ASSEMBLED_CRYSTAL = 17
    const val PLACED_CRYSTAL = 18
    const val PUSHED_BOULDER = 19
    const val RECEIVED_DAGGER = 20
    const val DEFEATED_SECOND_DEMON = 22
    const val COLLECTED_SACRED_WATER = 25
    const val COLLECTED_TOTEM = 30
    const val SUMMONED_FINAL_DEMON = 32
    const val DEFEATED_FINAL_DEMON = 35
    const val REPLACED_TOTEM = 40
    const val RECEIVED_GILDED_TOTEM = 45
    const val RETURNED_TO_RADIMUS = 50
    const val COMPLETE = 75

    const val RADIMUS = 400
    const val NOTES = 714
    const val COMPLETED_MAP = 715
    const val BULLROARER = 716
    const val GILDED_TOTEM = 750

    internal val progress = QuestProgress(PersistentVarp.LEGENDS_QUEST, COMPLETE, 4)
    internal val skillRequirements = mapOf(
        Skill.MAGIC to 56, Skill.MINING to 52, Skill.AGILITY to 50, Skill.CRAFTING to 50,
        Skill.SMITHING to 50, Skill.STRENGTH to 50, Skill.THIEVING to 50, Skill.WOODCUTTING to 50,
        Skill.HERBLORE to 45, Skill.PRAYER to 42)


    fun stage(player: Player): Int = progress.stage(player)

    internal fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (stage(player) != expected || !progress.advance(player, next)) return false
        if (expected == NOT_STARTED) refresh(player)
        return true
    }

    internal fun has(player: Player, id: Int): Boolean = id in player.inventory

    internal fun owns(player: Player, id: Int): Boolean =
        id in player.inventory || id in player.bank || id in player.equipment

    internal fun give(player: Player, id: Int, amount: Int = 1): Boolean {
        if (!player.isAlive) return false
        if (player.inventory.add(Item(id, amount))) return true
        player.sendMessage("You need more room in your inventory.")
        return false
    }

    internal fun flags(player: Player): Int = player.varpManager.getValue(PersistentVarp.LEGENDS_QUEST_FLAGS)

    internal fun flags(player: Player, value: Int) {
        player.varpManager.setValue(PersistentVarp.LEGENDS_QUEST_FLAGS, value)
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val flags = flags(player)
        val text = buildString {
            if (stage == COMPLETE) {
                append("@str@Radimus Erkle asked me to go to map the Kharazi Jungle. @str@In addition, he asked me to meet with the tribe of the @str@Kharazi Jungle and return with some sort of gift or token @str@to display in the Legends Guild.")
                append("|@str@Once I'd mapped the jungle I met up with a Kharazi tribe @str@member called Gujuo, he told me that his tribe was @str@scattered throughout the jungle. He asked me to make a @str@new Yommi tree totem pole in order to gather the peoples @str@of the Kharazi tribe together.")
                append("|@str@In the process of getting a Yommi tree, I released a @str@Shaman from being possessed by a Demon called @str@Nezikchened. I managed to slay the demon eventually but @str@he kept reappearing!")
                append("|@str@I eventually managed to slay the demon and replace the @str@evil totem pole with a good one. Gujuo managed to call all @str@of his people together and they rewarded me for my @str@efforts with a gilded totem pole which is now on display in @str@the Legends Guild for all to see.")
                append("|@str@Radimus Erkle granted me access to the Legends' Guild|@str@facilities.")
                append("|@red@QUEST COMPLETE!")
                return@buildString
            }

            if (stage == NOT_STARTED) {
                val requirements = LegendsGuild.requirements(player)
                append("@dbl@I can start this quest by speaking to @dre@Radimus Erkle@dbl@ in the")
                append("|@dre@Legends Guild@dbl@, North East of @dre@Ardougne@dbl@.")
                append("|@dbl@To start this quest I need to complete the following:-")
                var questReqsCompleted = true
                if (requirements.getValue("Heroes' Quest")) {
                    append("|@str@'Heroes Quest'")
                } else {
                    append("|@dre@'Heroes Quest'")
                    questReqsCompleted = false
                }
                if (requirements.getValue("Family Crest")) {
                    append("|@str@'Family Crest Quest'")
                } else {
                    append("|@dre@'Family Crest Quest'")
                    questReqsCompleted = false
                }
                if (requirements.getValue("Shilo Village")) {
                    append("|@str@'Shilo Village Quest'")
                } else {
                    append("|@dre@'Shilo Village Quest'")
                    questReqsCompleted = false
                }
                if (requirements.getValue("Underground Pass")) {
                    append("|@str@'Underground Pass Quest'")
                } else {
                    append("|@dre@'Underground Pass Quest'")
                    questReqsCompleted = false
                }
                if (requirements.getValue("Waterfall Quest")) {
                    append("|@str@'Waterfall Quest'")
                } else {
                    append("|@dre@'Waterfall Quest'")
                    questReqsCompleted = false
                }
                if (player.varpManager.getValue(PersistentVarp.QUEST_POINTS) >= 107) {
                    append("|@str@And gain a total of 107 quest points.")
                } else {
                    append("|@dbl@And gain a total of @dre@107 quest points@dbl@.")
                    questReqsCompleted = false
                }
                if (questReqsCompleted) {
                    append("|@dbl@I have all required @dre@quests@dbl@ and @dre@quest points@dbl@.")
                }
                append("|@dbl@To complete this quest I need:-")
                var skillReqsCompleted = true
                if (player.skill(Skill.MAGIC).staticLevel >= 56) {
                    append("|@str@Level 56 magic")
                } else {
                    append("|@dre@Level 56 magic")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.MINING).staticLevel >= 52) {
                    append("|@str@Level 52 mining")
                } else {
                    append("|@dre@Level 52 mining")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.AGILITY).staticLevel >= 50) {
                    append("|@str@Level 50 agility")
                } else {
                    append("|@dre@Level 50 agility")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.CRAFTING).staticLevel >= 50) {
                    append("|@str@Level 50 crafting")
                } else {
                    append("|@dre@Level 50 crafting")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.SMITHING).staticLevel >= 50) {
                    append("|@str@Level 50 smithing")
                } else {
                    append("|@dre@Level 50 smithing")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.STRENGTH).staticLevel >= 50) {
                    append("|@str@Level 50 strength")
                } else {
                    append("|@dre@Level 50 strength")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.THIEVING).staticLevel >= 50) {
                    append("|@str@Level 50 thieving")
                } else {
                    append("|@dre@Level 50 thieving")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.WOODCUTTING).staticLevel >= 50) {
                    append("|@str@Level 50 woodcutting")
                } else {
                    append("|@dre@Level 50 woodcutting")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.HERBLORE).staticLevel >= 45) {
                    append("|@str@Level 45 herblore")
                } else {
                    append("|@dre@Level 45 herblore")
                    skillReqsCompleted = false
                }
                if (player.skill(Skill.PRAYER).staticLevel >= 42) {
                    append("|@str@Level 42 prayer")
                } else {
                    append("|@dre@Level 42 prayer")
                    skillReqsCompleted = false
                }
                if (skillReqsCompleted) {
                    append("|@dbl@I have all the necessary skills to complete this quest")
                }
                return@buildString
            }

            if (stage >= SWUNG_BULLROARER) {
                append("@str@Radimus Erkle asked me to map the Kharazi jungle")
                append("|@str@and bring back a gift to display in the Legends Guild.")
            } else {
                append("@dre@Radimus Erkle@dbl@ asked me to map the @dre@Kharazi jungle@dbl@")
                append("|@dbl@and bring back a @dre@gift@dbl@ to display in the @dre@Legends Guild.")
            }

            if (stage >= MAPPED_JUNGLE) {
                append("|@str@I have mapped the Kharazi Jungle for Radimus Erkle.")
            } else {
                append("|@dbl@To get in to the @dre@Kharazi Jungle@dbl@ I'll need-:")
                append("|@dbl@An @dre@axe.")
                append("|@dbl@A @dre@machette.")
                append("|@dbl@The @dre@Radimus notes.")
                append("|@dbl@To map the @dre@Kharazi Jungle@dbl@ I'll need:-.")
                append("|@dre@Papyrus")
                append("|@dre@Charcoal")
            }

            if (stage >= SWUNG_BULLROARER) {
                append("|@str@A local forester took a copy of my Kharazi map and in")
                append("|@str@return I got a bullroarer which I used to attract 'Gujuo'.")
            } else if (stage == RECEIVED_BULLROARER) {
                append("|@str@A local forester took a copy of my Kharazi map and in")
                append("|@str@return I got a bullroarer which may attract a native.")
            } else if (stage == MAPPED_JUNGLE) {
                append("|@dbl@I need to make friends with a @dre@native@dbl@ and bring back")
                append("|@dbl@a @dre@gift@dbl@ which can be displayed in the @dre@Legends Guild.")
            }

            if (stage > AGREED_TO_RESCUE) {
                append("|@str@I agreed to help Gujuo by freeing a Shaman. The shaman @str@is in some caves in North West Kharazi.")
            } else if (stage == AGREED_TO_RESCUE) {
                append("|@dbl@I agreed to help @dre@Gujuo@dbl@ by releasing a @dre@Shaman@dbl@ who is @dbl@being held in some @dre@caves@dbl@ in @dre@North West Kharazi@dbl@.")
            } else if (stage == SWUNG_BULLROARER) {
                append("|@dbl@I've met '@dre@Gujuo@dbl@', a @dre@Kharazi Jungle native@dbl@. Perhaps I can @dbl@make friends with him?")
            } else if (stage == RECEIVED_BULLROARER) {
                append("|@dbl@I need to make friends with a @dre@native@dbl@ and bring back")
                append("|@dbl@a @dre@gift@dbl@ which can be displayed in the @dre@Legends Guild.")
            }

            if (stage >= SPOKE_TO_UNGADULU) {
                append("|@str@The Shaman Ungadulu is trapped in a flaming octagon.")
            } else if (stage == FOUND_CAVES) {
                append("|@dbl@I need to get some @dre@Yommi tree seeds@dbl@ from @dre@Ungadulu@dbl@.")
            }

            if (stage > SPOKE_TO_UNGADULU) {
                append("|@str@Ungadulu acted strange and mentioned sacred water.")
            } else if (stage == SPOKE_TO_UNGADULU) {
                append("|@dre@Ungadulu@dbl@ is acting weird and talking a lot of nonsense, @dbl@perhaps someone else can help me understand what he's @dbl@talking about.")
                append("|@dbl@I need to get some @dre@Yommi tree seeds@dbl@ from @dre@Ungadulu@dbl@.")
            }

            if (stage >= SUMMONED_FIRST_DEMON) {
                append("|@str@I used sacred water on flames to get into octagon.")
            } else if (stage >= FILLED_BOWL) {
                append("|@str@Gujuo said I need a blessed vessel of sun metal.")
            } else if (stage == LEARNED_ABOUT_WATER) {
                if (player.inventory.contains(722) || player.inventory.contains(725)) {
                    append("|@str@Gujuo said I need a blessed vessel of sun metal.")
                    append("|@dbl@I have a @dre@blessed golden bowl@dbl@, now I need some @dre@sacred @dre@water@dbl@.")
                } else if (player.inventory.contains(721) || player.inventory.contains(723) || player.inventory.contains(724)) {
                    append("|@str@Gujuo said I need a blessed vessel of sun metal.")
                    append("|@dbl@I have a @dre@golden bowl@dbl@, now it needs to be @dre@blessed@dbl@.")
                } else {
                    append("|@dbl@Gujuo mentioned a @dre@blessed vessel@dbl@ made from @dre@metal@dbl@ of the @dre@sun@dbl@. Perhaps I can get some @dre@sacred water@dbl@ with this?")
                }
            }

            if (stage >= SUMMONED_FIRST_DEMON) {
                append("|@str@I used the book of binding on Ungadulu and|@str@a demon called Nezikchened appeared. I think that @str@Ungadulu is possessed by this demon.")
            } else if (stage == FILLED_BOWL) {
                append("|@dbl@I have some @dre@sacred water@dbl@. @dre@Ungadulu@dbl@ mentioned that it @dbl@may help me to get closer to him. I need get some @dre@Yommi @dre@tree seeds@dbl@ from @dre@Ungadulu@dbl@.")
                if (player.inventory.contains(730)) {
                    append("|@dbl@I found a '@dre@book of binding@dbl@' which may give some clue as to @dbl@how I can release @dre@Ungadulu@dbl@.")
                }
            }

            if (stage >= DEFEATED_FIRST_DEMON) {
                append("|@str@I used the book of binding to force the demon @str@Nezikchened out of Ungadulu. I then slew the demon.")
            } else if (stage >= SUMMONED_FIRST_DEMON) {
                append("|@dbl@I need to release @dre@Ungadulu@dbl@ so that I can get some @dre@Yommi @dre@tree seeds@dbl@ from him.")
            }

            if (stage >= FOUND_DRY_POOL) {
                append("|@str@Ungadulu studies supernatural spirits!")
                append("|@str@I used sacred water to germinate the Yommi tree seeds @str@that Ungadulu gave me.")
            } else if (stage == GERMINATED_SEEDS) {
                append("|@dbl@I have some @dre@germinated Yommi tree seeds@dbl@. I just need to @dbl@plant them now in some @dre@fertile soil@dbl@.")
                append("|@dre@Ungadulu@dbl@ studies supernatural @dre@spirits!")
            } else if (stage == DEFEATED_FIRST_DEMON) {
                if (player.inventory.contains(735)) {
                    append("|@dbl@I have some @dre@Yommi tree seeds@dbl@ from @dre@Ungadulu@dbl@. I need to @dre@germinate@dbl@ them with @dre@sacred water@dbl@ before planting them in @dre@fertile soil@dbl@.")
                    append("|@dre@Ungadulu@dbl@ studies supernatural @dre@spirits!")
                } else {
                    append("|@dbl@I need to get some @dre@Yommi tree seeds@dbl@ from @dre@Ungadulu@dbl@ now @dbl@that I have released him from his possession.")
                }
            }

            if (stage >= ENTERED_LOWER_CAVE) {
                append("|@str@Gujuo said the sacred water source is in the Viyeldi caves. @str@I had to make a bravery potion in order to enter the @str@caves. The Viyeldi caves are under the caves where @str@Ungadulu is.")
            } else if (stage == LEARNED_ABOUT_SOURCE) {
                if (player.inventory.contains(739)) {
                    append("|@str@Gujuo said the sacred water source is in the Viyeldi caves.")
                    append("|@str@I have made a bravery potion in order to enter the caves.")
                    append("|@dbl@I need to find the @dre@Viyeldi @dbl@caves and the source of the @dre@sacred water@dbl@.")
                } else {
                    if (player.inventory.contains(1526) && player.inventory.contains(1528)) {
                        append("|@dbl@I need to make the @dre@bravery potion@dbl@ using @dbl@the @dre@Snake weed @dbl@and @dre@Ardrigal @dbl@I have.")
                    } else {
                        append("|@dre@Gujuo@dbl@ said the @dre@Viyeldi caves@dbl@ might be the @dre@source@dbl@ of the @dre@sacred water@dbl@. I need to make a @dre@bravery potion@dbl@ before I @dbl@can enter.")
                        append("|@dbl@I need to collect:-")
                        if (player.inventory.contains(1526)) {
                            append("|@str@I have snake weed.")
                        } else {
                            append("|@dre@Snake weed")
                        }
                        if (player.inventory.contains(1528)) {
                            append("|@str@I have Ardrigal.")
                        } else {
                            append("|@dre@Ardrigal.")
                        }
                    }
                }
            } else if (stage == FOUND_DRY_POOL) {
                append("|@dbl@I need to get some more @dre@sacred water@dbl@ in order for the @dre@Yommi tree@dbl@ to grow.")
            }

            if (stage == ASSEMBLED_CRYSTAL) {
                append("|@str@I fixed chunks of crystal into dragon heart shape.")
            } else if (stage == ENTERED_LOWER_CAVE) {
                append("|@dbl@I'm able to access the @dre@Viyeldi Caves@dbl@. I need to find the @dbl@source of @dre@sacred water@dbl@, which may be protected.")
                var crystalCount = 0
                if (player.inventory.contains(741)) {
                    crystalCount++
                }
                if (player.inventory.contains(742)) {
                    crystalCount++
                }
                if (player.inventory.contains(743)) {
                    crystalCount++
                }
                var crystalFurnaceCount = 0
                if (flags and (1 shl 26) != 0) {
                    crystalFurnaceCount++
                }
                if (flags and (1 shl 27) != 0) {
                    crystalFurnaceCount++
                }
                if (flags and (1 shl 28) != 0) {
                    crystalFurnaceCount++
                }
                if (crystalCount >= 2) {
                    append("|@dbl@I've found some @dre@crystals@dbl@, perhaps these will help?")
                } else if (crystalCount == 1) {
                    append("|@dbl@I've found a @dre@crystal@dbl@, perhaps this will help?")
                }
                if (crystalFurnaceCount >= 2) {
                    append("|@dbl@I've place some @dre@crystal chunks@dbl@ in a @dre@lava furnace@dbl@.")
                } else if (crystalFurnaceCount == 1) {
                    append("|@dbl@I've placed a @dre@crystal@dbl@ chunk in a @dre@lava furnace@dbl@.")
                }
            }

            if (stage == PLACED_CRYSTAL) {
                append("|@str@I made a glowing dragon heart stone from chunks of @str@crystal which gave me access to a strange cave.")
            } else if (stage == ASSEMBLED_CRYSTAL) {
                if (player.inventory.contains(745)) {
                    append("|@dbl@I have a @dre@glowing dragon heart@dbl@ crystal which might help me @dbl@to gain access to the @dre@sacred water@dbl@.")
                } else if (player.inventory.contains(744)) {
                    append("|@dbl@I have a @dre@Dragon heart@dbl@ crystal which might help me @dbl@to gain @dbl@access to the @dre@sacred water@dbl@.")
                } else {
                    append("|@dbl@I've lost the dragon heart crystal. I should try to get @dbl@more crystal chunks and make another dragon heart.")
                }
                append("|@dbl@I need to find the @dre@source@dbl@ of the @dre@sacred water@dbl@.")
            }

            if (stage == PUSHED_BOULDER) {
                append("|@str@A strange spirit seems to be guarding the sacred water.")
            } else if (stage == PLACED_CRYSTAL) {
                append("|@dbl@I need to find the source of the @dre@sacred water@dbl@ and collect @dbl@some so I can grow a @dre@Yommi tree@dbl@.")
            }

            if (stage >= DEFEATED_SECOND_DEMON && (flags and (1 shl 29) == 0)) {
                append("|@str@The spirit Echnid Zeikin gave me a dagger and asked me @str@to kill Viyeldi. The Spirit turned out to be a demon in @str@disguise. I wasn't tricked, though and I defeated the @str@demon with Ungadulu's help.")
            } else if (stage >= RECEIVED_DAGGER) {
                append("|@str@The spirit gave me a dagger and said I have to kill Viyeldi @str@with it if I want to get some sacred water.")
            }

            if (stage == RECEIVED_DAGGER && (flags and (1 shl 29) != 0)) {
                if (flags and (1 shl 30) != 0) {
                    append("|@str@I killed Viyeldi with the black dagger and I returned it to @str@the spirit, but it turned into the demon.")
                    append("|@dbl@I guess I'm going to have to defeat this @dre@demon@dbl@.")
                } else {
                    append("|@str@I've killed Viyeldi with a dagger the spirit gave me.")
                }
            }

            if (stage >= DEFEATED_SECOND_DEMON && (flags and (1 shl 29) != 0)) {
                append("|@str@I was tricked by the demon into killing Viyeldi but I @str@managed to destroy the demon in the end.")
            }

            if (stage == RECEIVED_DAGGER && (flags and (1 shl 30) == 0)) {
                if (flags and (1 shl 29) != 0) {
                    append("|@dbl@The @dre@Spirit@dbl@ said I should return the @dre@dagger@dbl@ to him.")
                } else {
                    append("|@dbl@The @dre@Spirit@dbl@ said I should return the @dre@dagger@dbl@ to him once I @dbl@had @dre@killed Viyeldi@dbl@.")
                }
                if (owns(player, 748)) {
                    append("@dbl@I told @dre@Ungadulu@dbl@ about the @dre@spirit@dbl@. Ungadulu may be able to help me.")
                } else if (player.inventory.contains(747) || player.equipment.contains(747) || player.inventory.contains(746) || player.equipment.contains(746)) {
                    if (flags and (1 shl 29) != 0) {
                        append("|@dbl@I have the @dre@dagger@dbl@ with which I killed @dre@Viyeldi@dbl@.")
                        append("|@dbl@The @dre@spirit@dbl@ asked me to return this.")
                    } else {
                        append("|@dbl@I have a death dagger from the @dre@spirit@dbl@, @dre@Echned Zekin@dbl@, the @dbl@spirit asked me to kill @dre@Viyeldi@dbl@.")
                    }
                }
            }

            if (stage >= SUMMONED_FINAL_DEMON) {
                append("|@str@I made a Yommi tree totem pole by growing a Yommi @str@tree and watering it with sacred water.")
            } else if (stage == COLLECTED_TOTEM) {
                append("|@str@I collected some sacred water in order to I made a totem @str@pole from a Yommi tree.")
            } else if (stage == COLLECTED_SACRED_WATER) {
                append("|@str@I now have some pure sacred water.")
            } else if (stage == DEFEATED_SECOND_DEMON) {
                append("|@str@I found the source of the sacred water!")
            } else if (stage == PUSHED_BOULDER || stage == RECEIVED_DAGGER) {
                append("|@dbl@I need to find a way to get some @dre@sacred water@dbl@.")
            }

            if (stage >= SUMMONED_FINAL_DEMON) {
                append("|@str@I used the totem pole on an evil totem pole and the demon @str@Nezikchened appeared again.")
            } else if (stage == COLLECTED_TOTEM) {
                append("|@dbl@I've got a @dre@Yommi tree totem pole@dbl@, I need to place this @dbl@somewhere so that @dre@Gujuo@dbl@ can gather his people together. @dbl@Perhaps then I can make @dre@friends@dbl@ with the Kharazi tribe.")
            } else if (stage == COLLECTED_SACRED_WATER) {
                append("|@dbl@I can now try to grow a @dre@Yommi tree@dbl@ in order to make a @dre@Yommi tree totem pole@dbl@.")
            } else if (stage == DEFEATED_SECOND_DEMON) {
                append("|@dbl@I need to collect some @dre@sacred water@dbl@ in order to grow a @dre@Yommi tree@dbl@ and make it into a @dre@totem pole@dbl@.")
            }

            if (stage >= DEFEATED_FINAL_DEMON) {
                if (flags and (1 shl 29) == 0) {
                    append("|@str@I fought Nezikchened and finally defeated him.")
                } else {
                    append("|@str@Nezikchened appeared and summoned the Viyeldi fighters.")
                    append("|@str@I fought them all and eventually defeated Nezikchened.")
                }
            } else if (stage == SUMMONED_FINAL_DEMON) {
                if ((flags and (1 shl 29) != 0) && ((flags ushr 4) and 7) < 7) {
                    append("|@dbl@I have to defeat the demon @dre@Nezikchened@dbl@ in order to @dbl@replace the @dre@evil totem pole.")
                } else {
                    append("|@dbl@I have to defeat the demon @dre@Nezikchened@dbl@ and the @dre@Viyeldi @dre@fighters@dbl@ in order to replace the evil totem pole.")
                }
            }

            if (stage >= RECEIVED_GILDED_TOTEM) {
                append("|@str@I replaced the evil totem with the good one I made.")
            } else if (stage >= DEFEATED_FINAL_DEMON) {
                if (player.inventory.contains(749)) {
                    append("|@dbl@I need to replace the @dre@evil totem pole@dbl@ with the one I made.")
                } else {
                    append("|@dbl@I don't have a totem pole, I need to make a new one.")
                }
            }

            if (stage > RECEIVED_GILDED_TOTEM) {
                append("|@str@After mapping the Kharazi Jungle for Radimus Erkle|@str@I freed the Kharazi tribe from the power a foul demon|@str@called Nezikchened.")
                append("|@str@In return for this heroic action the Kharazi tribe presented @str@me with a gilded totem pole.")
                append("|@str@I've handed the totem pole and map over to Radimus.")
            } else if (stage == RECEIVED_GILDED_TOTEM) {
                if (owns(player, GILDED_TOTEM)) {
                    append("|@str@Gujuo gave me a fine gilded totem pole for freeing the @str@Kharazi Jungle from Nezikchened's demonic power.")
                    append("|@dbl@The @dre@gilded totem pole@dbl@ will make a find addition to the @dre@Legends Guild@dbl@.")
                } else {
                    append("|@dbl@Perhaps @dre@Gujuo@dbl@ can call his people together now and I can @dbl@make @dre@friends@dbl@ with the @dre@Kharazi Jungle tribe@dbl@.")
                }
            }
            val numbers = listOf("zero", "one", "two", "three", "four")
            val completed = ((stage - RETURNED_TO_RADIMUS) / 5).coerceIn(0, 4)
            val remaining = 4 - completed
            val trainingSessions = numbers[remaining]
            val sessionLeft = if (remaining == 1) "session" else "sessions"
            val trainingCompleted = numbers[completed]
            val sessionCompleted = if (completed == 1) "session" else "sessions"

            if (stage > RETURNED_TO_RADIMUS) {
                append("|@str@The gilded totem pole is on display in the Legends Guild @str@for all to see.")
                if (completed > 0) {
                    append("|@str@Radimus has given me $trainingCompleted training $sessionCompleted as reward.")
                }
            } else if (stage == RETURNED_TO_RADIMUS) {
                append("|@dre@Radimus@dbl@ asked me to join him inside the @dre@Legends Guild@dbl@ to @dbl@discuss my reward.")
            }

            if (stage > RETURNED_TO_RADIMUS) {
                append("|@dre@Radimus Erkle@dbl@, the @dre@Grand Vizier@dbl@ of the @dre@Legends Guild@dbl@ has @dbl@offered me some @dre@training@dbl@ for completing the @dre@quest@dbl@.")
                append("|@dbl@I still have @dre@$trainingSessions@dbl@ training $sessionLeft with @dre@Radimus@dbl@.")
            }
        }
        val journal = QuestJournalInterface("The Legends Quest")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
