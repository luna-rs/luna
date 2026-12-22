package game.npc.spawn.darkmeyer

import game.npc.spawn.Townsfolk

// The vyres of the noble houses, whose pockets can be picked too.
Townsfolk.talk(9685..9714,
    "A mortal, up here? Somebody must have left a door open.",
    "My great-grandfather founded this house. He still will not let anybody forget it.",
    "The auction was a disappointment. Thin stock, all of it.",
    "You smell of the outside. How exotic.",
    "One simply does not go down to Meiyerditch. One sends for it.",
    "I had a mirror once. Dreadfully boring thing.",
    "Kindly keep your garlic to yourself.")
Townsfolk.talk(listOf(9727, 9728, 9731, 9732),
    "Up here we must ask before we bite. It is the law.",
    "Soon I will have wings and you will still have ankles.")
Townsfolk.talk(listOf(9743, 9744, 9745),
    "Grr. I'm on duty.",
    "They feed us well up here. Better than in Canifis, at any rate.")

Townsfolk.talk(mapOf(
    9588 to "Books outlive everybody, even us. That is why I prefer them for company.",
    9589 to "I keep this hall in order. You are not in order.",
    9590 to "The prisoners are not for petting.",
    9592 to "Psst! You haven't got a key on you, have you? A file? A sandwich?",
    9715 to "House Shadum does not receive callers without an invitation. You may admire the curtains, briefly.",
    9716 to "House Myrmel owns half of this street. We are in negotiations about the other half.",
    9717 to "House Jovkai remembers its friends. It remembers the others for much longer.",
    9722 to "Everything in here is priceless, so please don't ask me what it costs."))
