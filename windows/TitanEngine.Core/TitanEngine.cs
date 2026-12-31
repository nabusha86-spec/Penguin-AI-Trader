using System.Drawing;

namespace TitanEngine.Core;

public sealed record TitanCandle(int FrameIndex, float CenterX, float WickTop, float BodyTop,
    float BodyBottom, float WickBottom, bool Bullish);

public sealed record TitanAnalysis(string Direction, double BuyPercent, double SellPercent,
    string Trend, string Explanation, IReadOnlyList<string> Signals);

public sealed class TitanEngine
{
    public async Task<TitanAnalysis> AnalyzeFilesAsync(IReadOnlyList<string> framePaths)
    {
        if (framePaths.Count == 0)
            throw new ArgumentException("Нет реальных кадров графика для анализа");

        var frames = new List<List<TitanCandle>>(framePaths.Count);
        for (var i = 0; i < framePaths.Count; i++)
        {
            await using var stream = File.OpenRead(framePaths[i]);
            using var bitmap = new Bitmap(stream);
            using var scaled = ScaleForAnalysis(bitmap);
            frames.Add(DetectFrame(scaled, i));
        }

        var candles = Deduplicate(frames);
        if (candles.Count == 0)
            throw new InvalidOperationException("На выбранной области не распознаны японские свечи");
        return Score(candles);
    }

    private static Bitmap ScaleForAnalysis(Bitmap bitmap)
    {
        const int maxWidth = 900;
        const int maxHeight = 700;
        var scale = Math.Min(1f, Math.Min(maxWidth / (float)bitmap.Width, maxHeight / (float)bitmap.Height));
        if (scale >= 1f)
            return new Bitmap(bitmap);
        var width = Math.Max(1, (int)(bitmap.Width * scale));
        var height = Math.Max(1, (int)(bitmap.Height * scale));
        var resized = new Bitmap(width, height);
        using var graphics = Graphics.FromImage(resized);
        graphics.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.Bilinear;
        graphics.DrawImage(bitmap, 0, 0, width, height);
        return resized;
    }

    private static List<TitanCandle> Deduplicate(List<List<TitanCandle>> frames)
    {
        var result = new List<TitanCandle>();
        foreach (var frame in frames)
        foreach (var candle in frame.OrderBy(x => x.CenterX))
        {
            var duplicate = result.LastOrDefault(previous =>
                Math.Abs(previous.CenterX - candle.CenterX) <= 0.025f &&
                Math.Abs(previous.WickTop - candle.WickTop) <= 0.03f &&
                Math.Abs(previous.WickBottom - candle.WickBottom) <= 0.03f &&
                previous.Bullish == candle.Bullish);
            if (duplicate is null)
                result.Add(candle);
        }
        return result;
    }

    private static TitanAnalysis Score(List<TitanCandle> candles)
    {
        var ordered = candles.OrderBy(x => x.FrameIndex).ThenBy(x => x.CenterX).ToList();
        var closes = ordered.Select(x => -(double)(x.Bullish ? x.BodyTop : x.BodyBottom)).ToList();
        var frameHeight = ordered.Max(x => x.WickBottom - x.WickTop);
        var slope = RegressionSlope(closes);
        var trendStrength = Math.Abs(slope) / Math.Max(1f, frameHeight);
        var trend = trendStrength < 0.004f ? "боковое движение" :
            slope > 0 ? "восходящий тренд" : "нисходящий тренд";

        var latest = ordered.TakeLast(Math.Min(5, ordered.Count)).ToList();
        var previous = ordered.Take(Math.Max(0, ordered.Count - latest.Count)).ToList();
        var latestClose = closes[^1];
        var priorClose = previous.Count > 0 ? closes[previous.Count - 1] : latestClose;
        var momentum = latestClose - priorClose;
        var support = ordered.Max(x => x.WickBottom);
        var resistance = ordered.Min(x => x.WickTop);
        var supportDistance = Math.Abs(latestClose + support);
        var resistanceDistance = Math.Abs(latestClose + resistance);
        var lowerShadowRatio = ShadowRatio(latest[^1], upper: false);
        var upperShadowRatio = ShadowRatio(latest[^1], upper: true);
        var bullishCount = latest.Count(x => x.Bullish);
        var bearishCount = latest.Count - bullishCount;
        var signals = new List<string>();
        double buyScore = 50;
        double sellScore = 50;

        if (slope > 0)
        {
            buyScore += Math.Min(18, trendStrength * 900);
            signals.Add("Восходящий наклон подтверждается последовательностью закрытий");
        }
        else if (slope < 0)
        {
            sellScore += Math.Min(18, trendStrength * 900);
            signals.Add("Нисходящий наклон подтверждается последовательностью закрытий");
        }
        else signals.Add("Цены находятся в боковом диапазоне");

        if (momentum > frameHeight * 0.02f)
        {
            buyScore += 8;
            signals.Add("Последний импульс направлен вверх");
        }
        else if (momentum < -frameHeight * 0.02f)
        {
            sellScore += 8;
            signals.Add("Последний импульс направлен вниз");
        }

        if (bullishCount > bearishCount)
        {
            buyScore += (bullishCount - bearishCount) * 2.5;
            signals.Add("Бычьи свечи преобладают в последних кадрах");
        }
        else if (bearishCount > bullishCount)
        {
            sellScore += (bearishCount - bullishCount) * 2.5;
            signals.Add("Медвежьи свечи преобладают в последних кадрах");
        }

        if (lowerShadowRatio >= 1.5f && latest[^1].Bullish)
        {
            buyScore += 7;
            signals.Add("Длинная нижняя тень показывает отскок покупателей");
        }
        if (upperShadowRatio >= 1.5f && !latest[^1].Bullish)
        {
            sellScore += 7;
            signals.Add("Длинная верхняя тень показывает давление продавцов");
        }
        if (supportDistance <= frameHeight * 0.08f && lowerShadowRatio >= 1.2f)
        {
            buyScore += 9;
            signals.Add("Цена взаимодействует с локальной поддержкой");
        }
        if (resistanceDistance <= frameHeight * 0.08f && upperShadowRatio >= 1.2f)
        {
            sellScore += 9;
            signals.Add("Цена взаимодействует с локальным сопротивлением");
        }
        if (DetectEngulfing(ordered))
        {
            if (ordered[^1].Bullish)
            {
                buyScore += 8;
                signals.Add("Обнаружено бычье поглощение");
            }
            else
            {
                sellScore += 8;
                signals.Add("Обнаружено медвежье поглощение");
            }
        }

        var total = buyScore + sellScore;
        var buyPercent = buyScore / total * 100;
        buyPercent = Math.Clamp(buyPercent, 50, 90);
        var sellPercent = 100 - buyPercent;
        if (sellScore > buyScore)
        {
            sellPercent = Math.Clamp(sellScore / total * 100, 50, 90);
            buyPercent = 100 - sellPercent;
        }
        var direction = buyPercent >= sellPercent ? "BUY" : "SELL";
        var explanation = direction == "BUY"
            ? $"BUY. {trend}. {signals.FirstOrDefault() ?? "Структура свечей поддерживает продолжение вверх"}."
            : $"SELL. {trend}. {signals.FirstOrDefault() ?? "Структура свечей поддерживает продолжение вниз"}.";
        return new TitanAnalysis(direction, buyPercent, sellPercent, trend, explanation, signals);
    }

    private static bool DetectEngulfing(List<TitanCandle> candles)
    {
        if (candles.Count < 2) return false;
        var previous = candles[^2];
        var latest = candles[^1];
        var previousBody = Math.Abs(previous.BodyBottom - previous.BodyTop);
        var latestBody = Math.Abs(latest.BodyBottom - latest.BodyTop);
        return latestBody > previousBody * 1.15f &&
            latest.Bullish != previous.Bullish &&
            latest.BodyTop <= previous.BodyTop &&
            latest.BodyBottom >= previous.BodyBottom;
    }

    private static float ShadowRatio(TitanCandle candle, bool upper)
    {
        var body = Math.Max(1f, Math.Abs(candle.BodyBottom - candle.BodyTop));
        return upper ? (candle.BodyTop - candle.WickTop) / body :
            (candle.WickBottom - candle.BodyBottom) / body;
    }

    private static double RegressionSlope(List<double> values)
    {
        if (values.Count < 2) return 0;
        var xMean = (values.Count - 1) / 2d;
        var yMean = values.Average();
        var numerator = values.Select((value, i) => (i - xMean) * (value - yMean)).Sum();
        var denominator = values.Select((_, i) => Math.Pow(i - xMean, 2)).Sum();
        return denominator == 0 ? 0 : numerator / denominator;
    }

    private static List<TitanCandle> DetectFrame(Bitmap bitmap, int frameIndex)
    {
        var width = bitmap.Width;
        var height = bitmap.Height;
        var classes = new sbyte[width * height];
        for (var y = 0; y < height; y++)
        for (var x = 0; x < width; x++)
        {
            var color = bitmap.GetPixel(x, y);
            var r = color.R;
            var g = color.G;
            var b = color.B;
            classes[y * width + x] = g > 70 && g - r > 22 && g - b > 18 ? (sbyte)1 :
                r > 70 && r - g > 22 && r - b > 18 ? (sbyte)-1 : (sbyte)0;
        }

        var xCounts = new int[width];
        for (var x = 0; x < width; x++)
        for (var y = 0; y < height; y++)
            if (classes[y * width + x] != 0) xCounts[x]++;

        var clusters = new List<(int Start, int End)>();
        var start = -1;
        var previous = -1;
        for (var x = 0; x < width; x++)
        {
            var active = xCounts[x] >= 3;
            if (active && start < 0) start = x;
            if (active) previous = x;
            if (!active && start >= 0)
            {
                if (x - previous <= 3) continue;
                clusters.Add((start, previous));
                start = -1;
                previous = -1;
            }
        }
        if (start >= 0) clusters.Add((start, previous));

        var result = new List<TitanCandle>();
        foreach (var (clusterStart, clusterEnd) in clusters)
        {
            var candleWidth = clusterEnd - clusterStart + 1;
            if (candleWidth < 2 || candleWidth > width * 0.12f) continue;
            var yCounts = new int[height];
            for (var x = clusterStart; x <= clusterEnd; x++)
            for (var y = 0; y < height; y++)
                if (classes[y * width + x] != 0) yCounts[y]++;

            var denseThreshold = Math.Max(2, (int)(candleWidth * 0.32f));
            var dense = Enumerable.Range(0, height).Where(y => yCounts[y] >= denseThreshold).ToList();
            var colored = Enumerable.Range(0, height).Where(y => yCounts[y] > 0).ToList();
            if (colored.Count == 0) continue;
            var bodyTop = (dense.Count > 0 ? dense[0] : colored[0]) / (float)height;
            var bodyBottom = (dense.Count > 0 ? dense[^1] : colored[^1]) / (float)height;
            var wickTop = colored[0] / (float)height;
            var wickBottom = colored[^1] / (float)height;
            var candleHeight = wickBottom - wickTop;
            if (candleHeight < 3f / height || candleHeight > 0.65f) continue;
            var center = (clusterStart + clusterEnd) / 2;
            var bodyMid = (int)Math.Clamp((bodyTop + bodyBottom) / 2f * height, 0, height - 1);
            var bullish = classes[bodyMid * width + center] > 0;
            result.Add(new TitanCandle(frameIndex, center / (float)width,
                wickTop, bodyTop, bodyBottom, wickBottom, bullish));
        }
        return result;
    }
}
