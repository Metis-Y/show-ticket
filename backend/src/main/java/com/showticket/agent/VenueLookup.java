package com.showticket.agent;

import com.showticket.entity.Venue;
import com.showticket.mapper.VenueMapper;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Pattern;

@Service
public class VenueLookup {
    private static final Pattern ID = Pattern.compile("(?i)(?:场馆)?(?:id|编号|#)?\\s*(\\d+)");
    private final VenueMapper venues;

    public VenueLookup(VenueMapper venues) {
        this.venues = venues;
    }

    public record Query(String keyword) {}

    public record Card(String id, String name, String city, String area, String address, String openHours) {
        static Card from(Venue venue) {
            return new Card(venue.getId().toString(), venue.getName(), venue.getCity(), venue.getArea(),
                    venue.getAddress(), venue.getOpenHours());
        }
    }

    public record Result(String status, List<Card> venues) {}

    public Result query(Query query) {
        String keyword = query.keyword() == null ? "" : query.keyword().strip();
        if (keyword.isBlank() || keyword.length() > 64) return new Result("NEED_NAME", List.of());
        Long id = null;
        var match = ID.matcher(keyword);
        if (match.matches()) {
            try {
                id = Long.parseLong(match.group(1));
            } catch (NumberFormatException invalidId) {
                return new Result("NEED_NAME", List.of());
            }
            if (id < 1) return new Result("NEED_NAME", List.of());
        }
        var results = venues.findForAssistant(id, keyword);
        // 精确名称优先。同名场馆依然要让用户选择。
        var exact = results.stream().filter(v -> keyword.equalsIgnoreCase(v.getName())).toList();
        var matches = exact.isEmpty() ? results : exact;
        String status = switch (matches.size()) {
            case 0 -> "NOT_FOUND";
            case 1 -> "FOUND";
            default -> "AMBIGUOUS";
        };
        return new Result(status, matches.stream().limit(5).map(Card::from).toList());
    }

    // 未配置模型时只处理简单的场馆名称、编号和常用问法。
    Result localQuery(String message) {
        return localQuery(message, null);
    }

    Result localQuery(String message, Long previousId) {
        String keyword = message.strip().replaceFirst("^(?:(?:你好|请问|请|帮我|我想知道|查询|查一下|查查)[，,\\s]*)+", "")
                .replaceFirst("[？?。！!\\s]+$", "")
                .replaceFirst("(?:的)?(?:在哪|地址|位置|营业时间|开放时间|几点|什么时候|怎么走|怎么去|何时开|何时关).*$", "");
        if (previousId != null && keyword.matches("(那里|那儿|它|这里|这个场馆|该场馆|那)?")) {
            keyword = previousId.toString();
        }
        return query(new Query(keyword));
    }
}
