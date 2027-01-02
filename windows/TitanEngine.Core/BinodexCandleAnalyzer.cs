namespace TitanEngine.Core;

public sealed record BinodexCandle(
    DateTimeOffset OpenTime,
    DateTimeOffset CloseTime,
    double Open,
    double High,
    double Low,
    double Close,
    double Volume,
    bool IsFinal);

public sealed record BinodexCandleSignal(
    string Direction,
    double BuyPercent,
    double SellPercent,
    string Trend,
    string MarketStructure,
    string Impulse,
    string SupportResistance,
    string Warning,
    DateTimeOffset GeneratedAt,
    double? Price,
    BinodexCandle? CurrentCandle);

public sealed class BinodexCandleAnalyzer
{
    private readonly object _gate = new();
    private readonly List<BinodexCandle> _candles = new();
    private readonly List<(DateTimeOffset Time, double Price)> _ticks = new();

    public IReadOnlyList<BinodexCandle> Candles
    {
        get { lock (_gate) return _candles.ToArray(); }
    }

    public void AddTick(DateTimeOffset time, double price)
    {
        lock (_gate)
        {
            _ticks.Add((time, price));
            if (_ticks.Count > 10_000)
                _ticks.RemoveRange(0, _ticks.Count - 10_000);
        }
    }

    public void AddCandle(BinodexCandle candle)
    {
        lock (_gate)
        {
            var existing = _candles.FindIndex(x => x.OpenTime == candle.OpenTime);
            if (existing >= 0)
                _candles[existing] = candle;
            else
                _candles.Add(candle);
            _candles.Sort((left, right) => left.OpenTime.CompareTo(right.OpenTime));
            if (_candles.Count > 500)
                _candles.RemoveRange(0, _candles.Count - 500);
        }
    }

    public BinodexCandleSignal Analyze(int timeframeSeconds)
    {
        if (timeframeSeconds <= 0)
            throw new ArgumentOutOfRangeException(nameof(timeframeSeconds));

        List<BinodexCandle> candles;
        List<(DateTimeOffset Time, double Price)> ticks;
        lock (_gate)
        {
            candles = _candles.ToArray().ToList();
            ticks = _ticks.ToArray().ToList();
        }

        if (candles.Count == 0)
        {
            if (ticks.Count < 2)
                throw new InvalidOperationException("Недостаточно реальных тиков для свечного анализа");
            candles = BuildCandles(ticks, timeframeSeconds);
        }

        var latest = candles[^1];
        var prior = candles.Take(Math.Max(0, candles.Count - 1)).ToList();
        var recent = candles.TakeLast(Math.Min(20, candles.Count)).ToList();
        var closes = recent.Select(x => x.Close).ToList();
        var slope = RegressionSlope(closes);
        var averageBody = recent.Average(x => Math.Max(1e-12, Math.Abs(x.Close - x.Open)));
        var range = Math.Max(1e-12, recent.Max(x => x.High) - recent.Min(x => x.Low));
        var trend = ClassifyTrend(recent, slope, range);
        var impulse = AnalyzeImpulse(recent, averageBody);
        var supportResistance = AnalyzeSupportResistance(recent);
        var structure = AnalyzeStructure(recent);
        var warning = AnalyzeWarning(recent, ticks, latest);

        var buy = 50d;
        var sell = 50d;
        AddTrendScores(ref buy, ref sell, trend);
        AddImpulseScores(ref buy, ref sell, impulse);
        AddLevelScores(ref buy, ref sell, latest, supportResistance);
        AddSequenceScores(ref buy, ref sell, recent);
        AddTickScores(ref buy, ref sell, ticks, latest);

        var total = buy + sell;
        var buyPercent = Math.Clamp(buy / total * 100, 35, 85);
        var sellPercent = 100 - buyPercent;
        var direction = buyPercent >= sellPercent ? "BUY" : "SELL";
        if (warning.Length > 0)
        {
            buyPercent = Math.Clamp((buyPercent - 50) * 0.65 + 50, 35, 72);
            sellPercent = 100 - buyPercent;
            direction = buyPercent >= sellPercent ? "BUY" : "SELL";
        }

        return new BinodexCandleSignal(
            direction,
            buyPercent,
            sellPercent,
            trend,
            structure,
            impulse,
            supportResistance,
            warning,
            DateTimeOffset.UtcNow,
            latest.Close,
            latest);
    }

    private static List<BinodexCandle> BuildCandles(
        IReadOnlyList<(DateTimeOffset Time, double Price)> ticks,
        int timeframeSeconds)
    {
        var result = new Dictionary<DateTimeOffset, (DateTimeOffset OpenTime,
            DateTimeOffset CloseTime, double Open, double High, double Low, double Close,
            double Volume, bool IsFinal)>();
        foreach (var (time, price) in ticks)
        {
            var epochSeconds = time.ToUnixTimeSeconds();
            var openSeconds = epochSeconds - Math.Abs(epochSeconds) % timeframeSeconds;
            var openTime = DateTimeOffset.FromUnixTimeSeconds(openSeconds);
            var closeTime = openTime.AddSeconds(timeframeSeconds);
            if (!result.TryGetValue(openTime, out var candle))
            {
                candle = (openTime, closeTime, price, price, price, price, 0, false);
            }
            else
            {
                candle = (openTime, closeTime, candle.Open,
                    Math.Max(candle.High, price), Math.Min(candle.Low, price), price,
                    candle.Volume + 1, false);
            }
            result[openTime] = candle;
        }
        return result.Values
            .Select(x => new BinodexCandle(x.OpenTime, x.CloseTime, x.Open, x.High,
                x.Low, x.Close, x.Volume, x.CloseTime <= DateTimeOffset.UtcNow))
            .OrderBy(x => x.OpenTime)
            .ToList();
    }

    private static string ClassifyTrend(IReadOnlyList<BinodexCandle> candles,
        double slope, double range)
    {
        if (candles.Count < 3)
            return "Недостаточно свечей";
        var normalized = Math.Abs(slope) / Math.Max(range / candles.Count, 1e-12);
        if (normalized < 0.08)
            return "Отсутствует выраженный тренд";
        return slope > 0 ? "Восходящий тренд" : "Нисходящий тренд";
    }

    private static string AnalyzeImpulse(IReadOnlyList<BinodexCandle> candles,
        double averageBody)
    {
        if (candles.Count < 2)
            return "Недостаточно данных";
        var latest = candles[^1];
        var previous = candles[^2];
        var latestBody = latest.Close - latest.Open;
        var previousBody = previous.Close - previous.Open;
        var acceleration = Math.Abs(latestBody) - Math.Abs(previousBody);
        var direction = latestBody >= 0 ? "восходящий" : "нисходящий";
        var strength = Math.Abs(latestBody) / Math.Max(averageBody, 1e-12);
        var state = strength >= 1.35 ? "сильный" : strength >= 0.75 ? "умеренный" : "слабый";
        var change = acceleration > 0 ? "ускорение" : acceleration < 0 ? "замедление" : "стабильность";
        return $"{state} {direction} импульс, {change}";
    }

    private static string AnalyzeSupportResistance(IReadOnlyList<BinodexCandle> candles)
    {
        if (candles.Count < 3)
            return "Уровни не подтверждены";
        var support = candles.Min(x => x.Low);
        var resistance = candles.Max(x => x.High);
        var latest = candles[^1].Close;
        var range = Math.Max(resistance - support, 1e-12);
        var position = (latest - support) / range;
        if (position <= 0.25)
            return $"Цена у поддержки {support:F5}; верхняя граница {resistance:F5}";
        if (position >= 0.75)
            return $"Цена у сопротивления {resistance:F5}; нижняя граница {support:F5}";
        return $"Диапазон {support:F5} — {resistance:F5}; цена внутри";
    }

    private static string AnalyzeStructure(IReadOnlyList<BinodexCandle> candles)
    {
        if (candles.Count < 3)
            return "Недостаточно структуры";
        var highs = candles.Select(x => x.High).ToList();
        var lows = candles.Select(x => x.Low).ToList();
        var highRising = highs[^1] > highs[^2] && highs[^2] > highs[^3];
        var highFalling = highs[^1] < highs[^2] && highs[^2] < highs[^3];
        var lowRising = lows[^1] > lows[^2] && lows[^2] > lows[^3];
        var lowFalling = lows[^1] < lows[^2] && lows[^2] < lows[^3];
        if (highRising && lowRising)
            return "Максимумы и минимумы растут";
        if (highFalling && lowFalling)
            return "Максимумы и минимумы снижаются";
        if (highRising && lowFalling)
            return "Расширение диапазона";
        if (highFalling && lowRising)
            return "Сужение диапазона";
        return "Структура неоднозначна";
    }

    private static string AnalyzeWarning(IReadOnlyList<BinodexCandle> candles,
        IReadOnlyList<(DateTimeOffset Time, double Price)> ticks,
        BinodexCandle latest)
    {
        var warnings = new List<string>();
        var stale = ticks.Count > 0 && DateTimeOffset.UtcNow - ticks[^1].Time > TimeSpan.FromSeconds(15);
        if (stale)
            warnings.Add("реальные тики устарели");
        var body = Math.Abs(latest.Close - latest.Open);
        var range = Math.Max(latest.High - latest.Low, 1e-12);
        if (body / range < 0.15)
            warnings.Add("слабое тело свечи");
        if (candles.Count < 5)
            warnings.Add("мало закрытых свечей");
        return warnings.Count == 0 ? "" : "Слабый сигнал: " + string.Join(", ", warnings);
    }

    private static void AddTrendScores(ref double buy, ref double sell, string trend)
    {
        if (trend.StartsWith("Восходящий", StringComparison.Ordinal))
            buy += 12;
        else if (trend.StartsWith("Нисходящий", StringComparison.Ordinal))
            sell += 12;
    }

    private static void AddImpulseScores(ref double buy, ref double sell, string impulse)
    {
        if (impulse.Contains("восходящий", StringComparison.Ordinal))
            buy += impulse.Contains("сильный", StringComparison.Ordinal) ? 10 : 5;
        if (impulse.Contains("нисходящий", StringComparison.Ordinal))
            sell += impulse.Contains("сильный", StringComparison.Ordinal) ? 10 : 5;
        if (impulse.Contains("замедление", StringComparison.Ordinal))
        {
            buy -= 3;
            sell -= 3;
        }
    }

    private static void AddLevelScores(ref double buy, ref double sell,
        BinodexCandle latest, string levels)
    {
        if (levels.Contains("у поддержки", StringComparison.Ordinal))
            buy += 8;
        else if (levels.Contains("у сопротивления", StringComparison.Ordinal))
            sell += 8;
    }

    private static void AddSequenceScores(ref double buy, ref double sell,
        IReadOnlyList<BinodexCandle> candles)
    {
        if (candles.Count < 3)
            return;
        var bullish = candles.TakeLast(3).Count(x => x.Close > x.Open);
        var bearish = 3 - bullish;
        if (bullish > bearish)
            buy += (bullish - bearish) * 2;
        else if (bearish > bullish)
            sell += (bearish - bullish) * 2;
    }

    private static void AddTickScores(ref double buy, ref double sell,
        IReadOnlyList<(DateTimeOffset Time, double Price)> ticks, BinodexCandle latest)
    {
        var recent = ticks.TakeLast(Math.Min(20, ticks.Count)).ToList();
        if (recent.Count < 2)
            return;
        var change = recent[^1].Price - recent[0].Price;
        var threshold = Math.Max(Math.Abs(latest.Close - latest.Open) * 0.1, 1e-12);
        if (change > threshold)
            buy += 6;
        else if (change < -threshold)
            sell += 6;
    }

    private static double RegressionSlope(IReadOnlyList<double> values)
    {
        if (values.Count < 2)
            return 0;
        var xMean = (values.Count - 1) / 2d;
        var yMean = values.Average();
        var numerator = values.Select((value, i) => (i - xMean) * (value - yMean)).Sum();
        var denominator = values.Select((_, i) => Math.Pow(i - xMean, 2)).Sum();
        return denominator == 0 ? 0 : numerator / denominator;
    }
}
