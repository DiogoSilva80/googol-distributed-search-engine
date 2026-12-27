package web.websocket;

import common.Stats;

import java.util.List;

/*
    Mensagem enviada aos browsers por WebSocket (convertida em JSON).
    gatewayAvailable = false quando o servidor web perdeu a ligação à Gateway: o browser continua a
    mostrar as últimas estatísticas conhecidas, com um aviso de que podem estar desatualizadas.
*/
public record StatsMessage(boolean gatewayAvailable, List<Stats.SearchCount> topSearches,
                           List<Stats.BarrelStats> barrels) {

    public static StatsMessage of(Stats stats, boolean gatewayAvailable) {
        return new StatsMessage(gatewayAvailable, stats.topSearches(), stats.barrels());
    }
}
