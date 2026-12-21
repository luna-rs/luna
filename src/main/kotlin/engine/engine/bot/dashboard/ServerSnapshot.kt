package engine.bot.dashboard

import java.time.Instant

/**
 * The server and its world as a whole, for the top of the dashboard's home page.
 *
 * @property onlineSince When the server began to accept logins.
 * @property players How many real players are online. Only their number is known here, not who they are.
 * @property bots How many of the bots that the scheduler looks after are online. Those of an event are not among them.
 * @property botTarget How many bots the scheduler wants online, or 0 while it logs none in.
 * @property botAccounts How many bots there are, those that are offline included.
 * @property botExperience How many times the normal experience bots gain.
 * @property playerExperience How many times the normal experience players gain.
 * @author cbartram
 */
data class ServerSnapshot(val onlineSince: Instant,
                          val players: Int,
                          val bots: Int,
                          val botTarget: Int,
                          val botAccounts: Int,
                          val botExperience: Double,
                          val playerExperience: Double,
                          val load: ServerLoad)

/**
 * How busy the server is now and was lately. Memory is in mebibytes.
 *
 * The lists have one number for each sample, with the oldest first. All of them are equally long, and empty until the
 * first sample. They are lists of numbers rather than a list of samples because every fleet snapshot repeats them.
 *
 * @property time When the last sample was taken, or `null` before the first.
 * @property seconds How many seconds pass between two samples.
 * @property cores How many processor cores the server may use.
 * @property container Whether [memory] is that of the server's container. Without one it is that of the Java heap alone.
 * @property memoryLimit How much [memory] there may be. A container that takes more is killed.
 * @property heap How much of the Java heap was in use, with what the garbage collector has yet to free.
 * @property heapLimit How large the Java heap may become.
 * @property cpu How many cores were busy on average since the sample before.
 * @property memory How much memory was in use.
 * @property tick How many milliseconds a tick of the game took on average, or `null` when none ended since the sample
 * before.
 * @property slowestTick How many milliseconds the slowest of those ticks took.
 * @author cbartram
 */
data class ServerLoad(val time: Instant?,
                      val seconds: Int,
                      val cores: Int,
                      val container: Boolean,
                      val memoryLimit: Int,
                      val heap: Int,
                      val heapLimit: Int,
                      val cpu: List<Double>,
                      val memory: List<Int>,
                      val tick: List<Int?>,
                      val slowestTick: List<Int?>)
