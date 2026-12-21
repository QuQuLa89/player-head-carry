package com.ququla89.playerheadcarry.command

import com.ququla89.playerheadcarry.manager.CarryManager
import com.ququla89.playerheadcarry.model.HeadLocationState
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player

class PlayerHeadCarryCommand(private val carryManager: CarryManager) :
    CommandExecutor,
    TabCompleter {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        if (!sender.hasPermission("playerheadcarry.admin")) {
            sender.sendMessage(Component.text("権限がありません。", NamedTextColor.RED))
            return true
        }

        if (args.isEmpty() || args[0].equals("status", ignoreCase = true)) {
            val sessions = carryManager.allSessions()
            if (sessions.isEmpty()) {
                sender.sendMessage(Component.text("現在持ち運び中のプレイヤーはいません。", NamedTextColor.GRAY))
                return true
            }
            sender.sendMessage(Component.text("持ち運びセッション一覧 (${sessions.size}件):", NamedTextColor.GOLD))
            for (s in sessions) {
                val stateLabel =
                    when (val st = s.locationState) {
                        is HeadLocationState.HeldByPlayer -> "所持者=${st.holderUuid}"

                        is HeadLocationState.InContainer -> "コンテナ=(${st.pos.x}, ${st.pos.y}, ${st.pos.z})"

                        is HeadLocationState.InEntityInventory -> "エンティティ=${st.entityUuid}"

                        is HeadLocationState.InItemFrame -> "額縁=${st.frameUuid}"

                        is HeadLocationState.Dropped -> "ドロップ=(${st.lastPos.x}, ${st.lastPos.y}, ${st.lastPos.z})"

                        is HeadLocationState.PlacedBlock -> "設置=(${st.pos.x}, ${st.pos.y}, ${st.pos.z})"

                        is HeadLocationState.PendingResolution ->
                            when {
                                s.pendingDeath -> "死亡予約"
                                s.pendingReleaseLocation != null -> "解放予約"
                                else -> "保留中"
                            }
                    }
                sender.sendMessage(
                    Component.text(
                        "- ${s.victimName} [${s.sessionId.toString().take(8)}]: $stateLabel",
                        NamedTextColor.WHITE,
                    ),
                )
            }
            return true
        }

        if (args[0].equals("release", ignoreCase = true)) {
            if (args.size < 2) {
                sender.sendMessage(Component.text("使い方: /$label release <player>", NamedTextColor.YELLOW))
                return true
            }
            val targetName = args[1]
            val session =
                carryManager.allSessions().firstOrNull {
                    it.victimName.equals(targetName, ignoreCase = true)
                }
            if (session == null) {
                sender.sendMessage(Component.text("対象プレイヤーのセッションが見つかりません: $targetName", NamedTextColor.RED))
                return true
            }
            val releaseLocation =
                when (sender) {
                    is Player -> sender.location

                    else ->
                        sender.server.worlds
                            .first()
                            .spawnLocation
                }
            carryManager.releasePlayer(
                sessionId = session.sessionId,
                releaseLocation = releaseLocation,
                removePlacedBlock = true,
                notifyReason = "管理者により解放されました。",
            )
            sender.sendMessage(Component.text("${session.victimName} を解放しました。", NamedTextColor.GREEN))
            return true
        }

        sender.sendMessage(Component.text("使い方: /$label <status|release <player>>", NamedTextColor.YELLOW))
        return true
    }

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        alias: String,
        args: Array<out String>,
    ): List<String> {
        if (!sender.hasPermission("playerheadcarry.admin")) return emptyList()
        if (args.size == 1) {
            return listOf("status", "release").filter { it.startsWith(args[0], ignoreCase = true) }
        }
        if (args.size == 2 && args[0].equals("release", ignoreCase = true)) {
            return carryManager
                .allSessions()
                .map { it.victimName }
                .filter { it.startsWith(args[1], ignoreCase = true) }
        }
        return emptyList()
    }
}
