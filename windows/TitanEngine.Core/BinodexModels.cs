using System.Text.Json;

namespace TitanEngine.Core;

public sealed record BinodexMarketSnapshot(
    string Pair,
    double? Price,
    int? ExpirySeconds,
    DateTimeOffset? IntervalStart,
    DateTimeOffset? IntervalEnd,
    DateTimeOffset ObservedAt,
    string Source,
    string WebSocketUrl);

public sealed record BinodexTabState(
    string Url,
    string Title,
    string? Pair,
    int? ExpirySeconds,
    int? TimeframeSeconds,
    double? Price,
    IReadOnlyList<BinodexBrowserButton> Buttons);

public sealed record BinodexBrowserButton(
    string Text,
    string? Id,
    string? AriaLabel,
    string? DataAction,
    bool Enabled,
    bool Visible);

public sealed record BinodexObservedData(
    string WebSocketUrl,
    string Payload,
    string Source,
    DateTimeOffset ObservedAt);

public sealed record BinodexTradeConfirmation(
    string ActionId,
    string Direction,
    bool Ok,
    string? Reason,
    DateTimeOffset ObservedAt);

public sealed record BinodexMarketFrame(
    double? Price,
    double? Open,
    double? High,
    double? Low,
    double? Close,
    double? Volume,
    DateTimeOffset? Time,
    int? TimeframeSeconds,
    string? Pair);

public sealed class BinodexDataParser
{
    public static BinodexMarketFrame? ParseMarketFrame(BinodexObservedData observed)
    {
        try
        {
            using var document = JsonDocument.Parse(observed.Payload);
            var root = document.RootElement;
            var pair = FindString(root, "pair", "symbol", "asset", "instrument", "ticker");
            var time = FindTimestamp(root, "timestamp", "time", "serverTime", "date",
                "start", "openTime", "candleTime");
            var timeframe = FindInteger(root, "timeframe", "timeframeSeconds",
                "intervalSeconds", "period");
            var price = FindNumber(root, "price", "current", "value", "bid", "ask", "rate",
                "last");
            var open = FindNumber(root, "open", "o");
            var high = FindNumber(root, "high", "h");
            var low = FindNumber(root, "low", "l");
            var close = FindNumber(root, "close", "c");
            var volume = FindNumber(root, "volume", "vol", "v");

            if (open is null || high is null || low is null || close is null)
            {
                foreach (var array in EnumerateArrays(root))
                {
                    var values = array.EnumerateArray().ToArray();
                    if (values.Length < 5)
                        continue;
                    var numberValues = values.Take(6)
                        .Select(TryReadNumber)
                        .ToArray();
                    if (numberValues.Take(5).Any(x => x is null))
                        continue;
                    time ??= TryReadTimestamp(values[0]);
                    open ??= numberValues[1];
                    high ??= numberValues[2];
                    low ??= numberValues[3];
                    close ??= numberValues[4];
                    volume ??= numberValues.ElementAtOrDefault(5);
                    break;
                }
            }

            if (price is null && close is not null)
                price = close;
            if (price is null && open is null)
                return null;
            return new BinodexMarketFrame(price, open, high, low, close, volume,
                time ?? observed.ObservedAt, timeframe, pair);
        }
        catch (JsonException)
        {
            return null;
        }
    }

    public static BinodexMarketSnapshot? Parse(BinodexObservedData observed)
    {
        if (string.IsNullOrWhiteSpace(observed.Payload))
            return null;

        try
        {
            using var document = JsonDocument.Parse(observed.Payload);
            var root = document.RootElement;
            var pair = FindString(root, "pair", "symbol", "asset", "instrument", "ticker");
            var price = FindNumber(root, "price", "current", "value", "bid", "ask", "rate");
            var expiry = FindInteger(root, "expiration", "expiry", "expirationSeconds",
                "expirySeconds", "duration", "durationSeconds", "timeframe");
            var timestamp = FindTimestamp(root, "timestamp", "time", "serverTime", "date",
                "start", "openTime", "candleTime");

            if (pair is null && price is null && expiry is null && timestamp is null)
                return null;

            DateTimeOffset? intervalStart = null;
            DateTimeOffset? intervalEnd = null;
            if (timestamp is not null && expiry is not null)
            {
                var seconds = NormalizeExpiry(expiry.Value);
                intervalStart = timestamp.Value;
                intervalEnd = seconds is null ? null : timestamp.Value.AddSeconds(seconds.Value);
            }

            return new BinodexMarketSnapshot(
                pair ?? "—",
                price,
                expiry is null ? null : NormalizeExpiry(expiry.Value),
                intervalStart,
                intervalEnd,
                observed.ObservedAt,
                observed.Source,
                observed.WebSocketUrl);
        }
        catch (JsonException)
        {
            return null;
        }
    }

    private static int? NormalizeExpiry(int seconds)
    {
        if (seconds is <= 0 or > 86400)
            return null;
        return seconds;
    }

    private static string? FindString(JsonElement root, params string[] names)
    {
        foreach (var (name, value) in Enumerate(root))
        {
            if (names.Contains(name, StringComparer.OrdinalIgnoreCase) &&
                value.ValueKind == JsonValueKind.String)
                return value.GetString();
        }
        return null;
    }

    private static double? FindNumber(JsonElement root, params string[] names)
    {
        foreach (var (name, value) in Enumerate(root))
        {
            if (!names.Contains(name, StringComparer.OrdinalIgnoreCase))
                continue;
            if (value.ValueKind == JsonValueKind.Number && value.TryGetDouble(out var number))
                return number;
        }
        return null;
    }

    private static int? FindInteger(JsonElement root, params string[] names)
    {
        foreach (var (name, value) in Enumerate(root))
        {
            if (!names.Contains(name, StringComparer.OrdinalIgnoreCase))
                continue;
            if (value.ValueKind == JsonValueKind.Number && value.TryGetInt32(out var number))
                return number;
            if (value.ValueKind == JsonValueKind.String &&
                int.TryParse(value.GetString(), out number))
                return number;
        }
        return null;
    }

    private static DateTimeOffset? FindTimestamp(JsonElement root, params string[] names)
    {
        foreach (var (name, value) in Enumerate(root))
        {
            if (!names.Contains(name, StringComparer.OrdinalIgnoreCase))
                continue;
            if (value.ValueKind == JsonValueKind.Number && value.TryGetInt64(out var number))
            {
                if (number > 10_000_000_000)
                    return DateTimeOffset.FromUnixTimeMilliseconds(number);
                return DateTimeOffset.FromUnixTimeSeconds(number);
            }
            if (value.ValueKind == JsonValueKind.String &&
                DateTimeOffset.TryParse(value.GetString(), out var parsed))
                return parsed;
        }
        return null;
    }

    private static IEnumerable<(string Name, JsonElement Value)> Enumerate(JsonElement element)
    {
        if (element.ValueKind == JsonValueKind.Object)
        {
            foreach (var property in element.EnumerateObject())
            {
                yield return (property.Name, property.Value);
                if (property.Value.ValueKind is JsonValueKind.Object or JsonValueKind.Array)
                foreach (var nested in Enumerate(property.Value))
                    yield return nested;
            }
        }
        else if (element.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in element.EnumerateArray())
            foreach (var nested in Enumerate(item))
                yield return nested;
        }
    }

    private static IEnumerable<JsonElement> EnumerateArrays(JsonElement element)
    {
        if (element.ValueKind == JsonValueKind.Array)
        {
            yield return element;
            foreach (var item in element.EnumerateArray())
            foreach (var nested in EnumerateArrays(item))
                yield return nested;
        }
        else if (element.ValueKind == JsonValueKind.Object)
        {
            foreach (var property in element.EnumerateObject())
            foreach (var nested in EnumerateArrays(property.Value))
                yield return nested;
        }
    }

    private static double? TryReadNumber(JsonElement element)
    {
        if (element.ValueKind == JsonValueKind.Number && element.TryGetDouble(out var number))
            return number;
        if (element.ValueKind == JsonValueKind.String &&
            double.TryParse(element.GetString(), out number))
            return number;
        return null;
    }

    private static DateTimeOffset? TryReadTimestamp(JsonElement element)
    {
        if (element.ValueKind == JsonValueKind.Number && element.TryGetInt64(out var number))
            return number > 10_000_000_000
                ? DateTimeOffset.FromUnixTimeMilliseconds(number)
                : DateTimeOffset.FromUnixTimeSeconds(number);
        if (element.ValueKind == JsonValueKind.String &&
            DateTimeOffset.TryParse(element.GetString(), out var parsed))
            return parsed;
        return null;
    }
}
