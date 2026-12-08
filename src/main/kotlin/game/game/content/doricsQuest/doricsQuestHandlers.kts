package game.content.doricsQuest

import api.predef.*
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { DoricsQuest.refresh(plr) }
button(DoricsQuest.JOURNAL_BUTTON) { DoricsQuest.journal(plr) }
