using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Mvc;
using MongoDB.Bson;
using MongoDB.Bson.Serialization.Attributes;
using MongoDB.Driver;
using MongoDB.Driver.GridFS;
using System.Text.Json.Serialization;

DotNetEnv.Env.TraversePath().Load();

var builder = WebApplication.CreateBuilder(args);

builder.Services.AddEndpointsApiExplorer();
builder.Services.AddSwaggerGen();
builder.Services.AddCors(options =>
{
    // Real browsers attach an Origin header even to same-origin POST requests (unlike curl,
    // which sends none). Behind the nginx reverse proxy, the "true" origin is whatever hostname
    // the browser loaded the app from - a Cloudflare Tunnel URL that's different and
    // unpredictable every run. An exact-match allowlist (WithOrigins) here would reject every
    // one of those, even though nginx already guarantees the request is same-origin from the
    // browser's own perspective. Allowing any origin is safe specifically because nginx is the
    // only thing that can ever reach this service.
    options.AddDefaultPolicy(policy => policy.SetIsOriginAllowed(_ => true)
        .AllowAnyHeader()
        .AllowAnyMethod()
        .AllowCredentials());
});

builder.Services.AddSingleton<IMongoDatabase>(sp =>
{
    var connection = builder.Configuration["Mongo:ConnectionString"] ?? "mongodb://localhost:27017";
    var database = builder.Configuration["Mongo:Database"] ?? "insurance_documents";
    return new MongoClient(connection).GetDatabase(database);
});

builder.Services.AddSingleton<IGridFSBucket>(sp =>
    new GridFSBucket(sp.GetRequiredService<IMongoDatabase>(), new GridFSBucketOptions { BucketName = "documents" }));

builder.Services.AddSingleton<IMongoCollection<DocumentRecord>>(sp =>
    sp.GetRequiredService<IMongoDatabase>().GetCollection<DocumentRecord>("document_metadata"));

builder.Services.AddHttpClient();

var app = builder.Build();

// Base URL of the Python AI Document Analysis service. Configurable via appsettings.json
// ("AiAnalysis:BaseUrl") or the AiAnalysis__BaseUrl environment variable / .env entry.
var aiAnalysisBaseUrl = (app.Configuration["AiAnalysis:BaseUrl"] ?? "http://localhost:8085").TrimEnd('/');

app.UseSwagger();
app.UseSwaggerUI();
app.UseCors();

var allowedTypes = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
{
    "application/pdf",
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/heic",
    "video/mp4",
    "video/quicktime"
};

app.MapGet("/api/documents/reference/{referenceType}/{referenceId}", async (
    string referenceType,
    string referenceId,
    IMongoCollection<DocumentRecord> documents) =>
{
    var filter = Builders<DocumentRecord>.Filter.Eq(x => x.ReferenceType, referenceType.ToUpperInvariant()) &
                 Builders<DocumentRecord>.Filter.Eq(x => x.ReferenceId, referenceId);
    return await documents.Find(filter).SortByDescending(x => x.UploadedAt).ToListAsync();
});

app.MapGet("/api/documents", async (
    string? status,
    string? referenceType,
    IMongoCollection<DocumentRecord> documents) =>
{
    var filter = Builders<DocumentRecord>.Filter.Empty;
    if (!string.IsNullOrWhiteSpace(status))
    {
        filter &= Builders<DocumentRecord>.Filter.Eq(x => x.VerificationStatus, status.ToUpperInvariant());
    }
    if (!string.IsNullOrWhiteSpace(referenceType))
    {
        filter &= Builders<DocumentRecord>.Filter.Eq(x => x.ReferenceType, referenceType.ToUpperInvariant());
    }
    return await documents.Find(filter).SortByDescending(x => x.UploadedAt).ToListAsync();
});

app.MapGet("/api/documents/{id}", async (string id, IMongoCollection<DocumentRecord> documents) =>
{
    var document = await documents.Find(x => x.Id == id).FirstOrDefaultAsync();
    return document is null ? Results.NotFound(new { message = "Document not found." }) : Results.Ok(document);
});

app.MapGet("/api/documents/{id}/file", async (string id, IMongoCollection<DocumentRecord> documents, IGridFSBucket bucket) =>
{
    var document = await documents.Find(x => x.Id == id).FirstOrDefaultAsync();
    if (document is null || document.GridFsId is null)
    {
        return Results.NotFound(new { message = "Document file not found." });
    }
    Stream stream;
    try
    {
        stream = await bucket.OpenDownloadStreamAsync(ObjectId.Parse(document.GridFsId));
    }
    catch (GridFSFileNotFoundException)
    {
        return Results.NotFound(new { message = "Document file not found." });
    }
    // No fileDownloadName here on purpose: passing it sets Content-Disposition: attachment,
    // which forces a download instead of letting the browser render PDFs/images inline.
    return Results.Stream(stream, document.ContentType);
});

app.MapPost("/api/documents", async (
    [FromForm] DocumentUploadRequest request,
    IMongoCollection<DocumentRecord> documents,
    IGridFSBucket bucket) =>
{
    if (request.File.Length == 0)
    {
        return Results.BadRequest(new { message = "File is required." });
    }
    if (!allowedTypes.Contains(request.File.ContentType))
    {
        return Results.BadRequest(new { message = "Unsupported document type." });
    }
    if (request.File.Length > 10 * 1024 * 1024)
    {
        return Results.BadRequest(new { message = "Files must be 10 MB or smaller." });
    }

    await using var content = new MemoryStream();
    await request.File.CopyToAsync(content);
    var bytes = content.ToArray();

    if (!MatchesDeclaredType(bytes, request.File.ContentType))
    {
        return Results.BadRequest(new { message = "File content does not match its declared type." });
    }

    var gridFsId = await bucket.UploadFromBytesAsync(request.File.FileName, bytes, new GridFSUploadOptions
    {
        Metadata = new BsonDocument { { "contentType", request.File.ContentType } }
    });

    var record = new DocumentRecord
    {
        Id = ObjectId.GenerateNewId().ToString(),
        ReferenceType = request.ReferenceType.ToUpperInvariant(),
        ReferenceId = request.ReferenceId,
        DocumentType = request.DocumentType,
        OriginalFileName = request.File.FileName,
        ContentType = request.File.ContentType,
        FileSize = request.File.Length,
        GridFsId = gridFsId.ToString(),
        StorageProvider = "MONGODB_GRIDFS",
        StorageKey = gridFsId.ToString(),
        VerificationStatus = "PENDING",
        UploadedBy = request.UploadedBy,
        UploadedAt = DateTime.UtcNow
    };

    await documents.InsertOneAsync(record);
    return Results.Created($"/api/documents/{record.Id}", record);
}).DisableAntiforgery();

app.MapPatch("/api/documents/{id}/verify", async (
    string id,
    VerifyDocumentRequest request,
    IMongoCollection<DocumentRecord> documents) =>
{
    var update = Builders<DocumentRecord>.Update
        .Set(x => x.VerificationStatus, request.Status.ToUpperInvariant())
        .Set(x => x.VerifiedBy, request.VerifiedBy)
        .Set(x => x.VerifiedAt, DateTime.UtcNow)
        .Set(x => x.Remarks, request.Remarks);
    var result = await documents.FindOneAndUpdateAsync(x => x.Id == id, update,
        new FindOneAndUpdateOptions<DocumentRecord> { ReturnDocument = ReturnDocument.After });
    return result is null ? Results.NotFound(new { message = "Document not found." }) : Results.Ok(result);
});

app.MapPost("/api/documents/{id}/analyze", async (
    string id,
    IMongoCollection<DocumentRecord> documents,
    IGridFSBucket bucket,
    IHttpClientFactory httpClientFactory) =>
{
    var document = await documents.Find(x => x.Id == id).FirstOrDefaultAsync();
    if (document is null)
    {
        return Results.NotFound(new { message = "Document not found." });
    }
    if (document.GridFsId is null)
    {
        return Results.BadRequest(new { message = "This document has no stored file to analyze." });
    }

    byte[] fileBytes;
    try
    {
        fileBytes = await bucket.DownloadAsBytesAsync(ObjectId.Parse(document.GridFsId));
    }
    catch (GridFSFileNotFoundException)
    {
        return Results.NotFound(new { message = "Document file not found." });
    }

    var httpClient = httpClientFactory.CreateClient();
    httpClient.Timeout = TimeSpan.FromSeconds(150);

    using var formContent = new MultipartFormDataContent();
    var fileContent = new ByteArrayContent(fileBytes);
    fileContent.Headers.ContentType = MediaTypeHeaderValue.TryParse(document.ContentType, out var parsedType)
        ? parsedType
        : new MediaTypeHeaderValue("application/octet-stream");
    formContent.Add(fileContent, "file", document.OriginalFileName);

    HttpResponseMessage aiResponse;
    try
    {
        aiResponse = await httpClient.PostAsync($"{aiAnalysisBaseUrl}/analyze", formContent);
    }
    catch (Exception ex)
    {
        return Results.Problem($"The AI analysis service is unavailable: {ex.Message}", statusCode: 502);
    }

    var responseBody = await aiResponse.Content.ReadAsStringAsync();

    if (!aiResponse.IsSuccessStatusCode)
    {
        var message = ExtractAiErrorMessage(responseBody) ?? "AI analysis failed.";
        return Results.Problem(message, statusCode: (int)aiResponse.StatusCode);
    }

    AiAnalysisEnvelope? envelope;
    try
    {
        envelope = JsonSerializer.Deserialize<AiAnalysisEnvelope>(responseBody,
            new JsonSerializerOptions { PropertyNameCaseInsensitive = true });
    }
    catch (JsonException)
    {
        return Results.Problem("The AI analysis service returned an unexpected response.", statusCode: 502);
    }

    if (envelope is null || envelope.Analysis is null)
    {
        return Results.Problem("The AI analysis service returned an empty response.", statusCode: 502);
    }

    var update = Builders<DocumentRecord>.Update
        .Set(x => x.AiAnalysis, envelope)
        .Set(x => x.AiAnalyzedAt, DateTime.UtcNow);
    var updated = await documents.FindOneAndUpdateAsync(x => x.Id == id, update,
        new FindOneAndUpdateOptions<DocumentRecord> { ReturnDocument = ReturnDocument.After });
    return updated is null ? Results.NotFound(new { message = "Document not found." }) : Results.Ok(updated);
});

app.MapDelete("/api/documents/{id}", async (string id, IMongoCollection<DocumentRecord> documents, IGridFSBucket bucket) =>
{
    var document = await documents.Find(x => x.Id == id).FirstOrDefaultAsync();
    if (document is null)
    {
        return Results.NotFound(new { message = "Document not found." });
    }
    if (document.GridFsId is not null)
    {
        try
        {
            await bucket.DeleteAsync(ObjectId.Parse(document.GridFsId));
        }
        catch (GridFSFileNotFoundException)
        {
            // Metadata row outlived its file; still remove the metadata below.
        }
    }
    await documents.DeleteOneAsync(x => x.Id == id);
    return Results.NoContent();
});

app.Run();

static string? ExtractAiErrorMessage(string responseBody)
{
    try
    {
        using var doc = JsonDocument.Parse(responseBody);
        if (doc.RootElement.TryGetProperty("error", out var errorProp) && errorProp.ValueKind == JsonValueKind.String)
        {
            return errorProp.GetString();
        }
    }
    catch (JsonException)
    {
        // Response body wasn't JSON; fall through and let the caller use its own default message.
    }
    return null;
}

static bool MatchesDeclaredType(byte[] bytes, string contentType)
{
    if (bytes.Length < 12)
    {
        return false;
    }
    string Box(int offset) => Encoding.ASCII.GetString(bytes, offset, 4);
    return contentType.ToLowerInvariant() switch
    {
        "application/pdf" => bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44 && bytes[3] == 0x46,
        "image/jpeg" => bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF,
        "image/png" => bytes[0] == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47,
        "image/webp" => Box(0) == "RIFF" && Box(8) == "WEBP",
        "image/heic" => Box(4) == "ftyp",
        "video/mp4" => Box(4) == "ftyp",
        "video/quicktime" => Box(4) is "ftyp" or "moov" or "free" or "wide" or "mdat",
        _ => false,
    };
}

public sealed class DocumentRecord
{
    [BsonId]
    public string Id { get; set; } = "";
    public string ReferenceType { get; set; } = "";
    public string ReferenceId { get; set; } = "";
    public string DocumentType { get; set; } = "";
    public string OriginalFileName { get; set; } = "";
    public string ContentType { get; set; } = "";
    public long FileSize { get; set; }
    public string? GridFsId { get; set; }
    public string StorageProvider { get; set; } = "";
    public string StorageKey { get; set; } = "";
    public string VerificationStatus { get; set; } = "PENDING";
    public long UploadedBy { get; set; }
    public DateTime UploadedAt { get; set; }
    public long? VerifiedBy { get; set; }
    public DateTime? VerifiedAt { get; set; }
    public string? Remarks { get; set; }
    public AiAnalysisEnvelope? AiAnalysis { get; set; }
    public DateTime? AiAnalyzedAt { get; set; }
}

/// <summary>
/// Wraps the AI Document Analysis service's response: which model/preprocessing was used, plus
/// the structured analysis itself. Stored as-is on the document record so an admin doesn't have
/// to re-run analysis (and re-spend AI credits) just to view results again.
/// </summary>
public sealed class AiAnalysisEnvelope
{
    public string Model { get; set; } = "";
    public DateTime? AnalyzedAt { get; set; }
    public string SourceType { get; set; } = "";
    public int PagesAnalyzed { get; set; }
    public int TotalPages { get; set; }
    public bool Truncated { get; set; }
    public DocumentAnalysisResult? Analysis { get; set; }
}

public sealed class DocumentAnalysisResult
{
    public string DocumentType { get; set; } = "";
    public string DocumentTypeConfidence { get; set; } = "";
    public string Language { get; set; } = "";
    public string LanguageConfidence { get; set; } = "";
    public string Summary { get; set; } = "";
    public string ExtractedInformation { get; set; } = "";
    public List<FieldValueConfidence> StructuredFields { get; set; } = new();
    public List<string> Entities { get; set; } = new();
    public List<LabelValueConfidence> ImportantDates { get; set; } = new();
    public List<LabelValueConfidence> ImportantNumbers { get; set; } = new();
    public List<string> Names { get; set; } = new();
    public List<string> Addresses { get; set; } = new();
    public List<LabelValueConfidence> Ids { get; set; } = new();
    public List<LabelValueConfidence> ReferenceNumbers { get; set; } = new();
    public List<string> FinancialInformation { get; set; } = new();
    public List<string> MedicalInformation { get; set; } = new();
    public List<string> Observations { get; set; } = new();
    public List<ManualVerificationItem> FieldsRequiringManualVerification { get; set; } = new();
    public string OverallConfidence { get; set; } = "";
}

public sealed class FieldValueConfidence
{
    public string Field { get; set; } = "";
    public string Value { get; set; } = "";
    public string Confidence { get; set; } = "";
}

public sealed class LabelValueConfidence
{
    public string Label { get; set; } = "";
    public string Value { get; set; } = "";
    public string Confidence { get; set; } = "";
}

public sealed class ManualVerificationItem
{
    public string Field { get; set; } = "";
    public string Value { get; set; } = "";
    public string Reason { get; set; } = "";
}

public sealed class DocumentUploadRequest
{
    public string ReferenceType { get; set; } = "";
    public string ReferenceId { get; set; } = "";
    public string DocumentType { get; set; } = "";
    public long UploadedBy { get; set; }
    public IFormFile File { get; set; } = default!;
}

public sealed record VerifyDocumentRequest(string Status, long VerifiedBy, string? Remarks);
