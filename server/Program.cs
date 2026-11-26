using Microsoft.AspNetCore.Authentication;
using System.Security.Claims;
using System.Text.Json;
using Microsoft.AspNetCore.Authentication.Cookies;
using Microsoft.AspNetCore.Identity;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.AspNetCore.StaticFiles;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.FileProviders;

if (args is ["hash-password"])
{
    Console.Error.WriteLine("Enter a password on stdin.");
    var password = Console.ReadLine() ?? "";
    if (password.Length < 12) throw new ArgumentException("Use at least 12 characters.");
    Console.WriteLine(new PasswordHasher<string>().HashPassword("", password));
    return;
}
var builder = WebApplication.CreateBuilder(args);
var accounts = builder.Configuration.GetSection("Staff").GetChildren().ToDictionary(
    account => account.Key, account => (Hash: account["Hash"] ?? "", Admin: account.GetValue<bool>("Admin")),
    StringComparer.OrdinalIgnoreCase);
if (accounts.Count == 0 || accounts.Values.Any(account => account.Hash.Length == 0))
    throw new InvalidOperationException("Configure Staff accounts and their password hashes.");
var root = Path.GetFullPath(builder.Configuration["DataRoot"] ?? "../data");
Directory.CreateDirectory(root);
builder.Services.AddSingleton(new Paths(root));
builder.Services.AddDataProtection().SetApplicationName("Spinshot").PersistKeysToFileSystem(Directory.CreateDirectory(Path.Combine(root, "keys")));
builder.Services.AddDbContext<Store>(options => options.UseNpgsql(
    builder.Configuration.GetConnectionString("Spinshot") ?? throw new InvalidOperationException("Configure ConnectionStrings__Spinshot.")));
builder.Services.AddAuthentication(CookieAuthenticationDefaults.AuthenticationScheme).AddCookie(options =>
{
    options.Cookie.Name = "spinshot_session";
    options.Cookie.HttpOnly = true;
    options.Cookie.SecurePolicy = CookieSecurePolicy.Always;
    options.Cookie.SameSite = SameSiteMode.Strict;
    options.Events.OnRedirectToLogin = context => { context.Response.StatusCode = 401; return Task.CompletedTask; };
    options.Events.OnRedirectToAccessDenied = context => { context.Response.StatusCode = 403; return Task.CompletedTask; };
});
builder.Services.AddAuthorization();
builder.Services.AddHostedService<Generation>();
var app = builder.Build();
using (var scope = app.Services.CreateScope())
    await scope.ServiceProvider.GetRequiredService<Store>().Database.EnsureCreatedAsync();

var admin = Path.Combine(root, "admin");
if (Directory.Exists(admin))
{
    var files = new PhysicalFileProvider(admin);
    app.UseDefaultFiles(new DefaultFilesOptions { FileProvider = files });
    app.UseStaticFiles(new StaticFileOptions { FileProvider = files });
}
app.MapGet("/health", async (Store db) => await db.Database.CanConnectAsync() ? Results.Ok() : Results.StatusCode(503));
app.MapPost("/api/login", async (Login login, HttpContext context) =>
{
    if (login.Username is null || login.Password is null || !accounts.TryGetValue(login.Username, out var account) ||
        new PasswordHasher<string>().VerifyHashedPassword("", account.Hash, login.Password) == PasswordVerificationResult.Failed)
        return Results.Unauthorized();
    var identity = new ClaimsIdentity([
        new Claim(ClaimTypes.Name, login.Username.ToLowerInvariant()),
        new Claim(ClaimTypes.Role, account.Admin ? "admin" : "staff")
    ], CookieAuthenticationDefaults.AuthenticationScheme);
    await context.SignInAsync(CookieAuthenticationDefaults.AuthenticationScheme, new ClaimsPrincipal(identity),
        new Microsoft.AspNetCore.Authentication.AuthenticationProperties { IsPersistent = true });
    return Results.Ok(new { account.Admin });
});

var api = app.MapGroup("/api").RequireAuthorization();
api.MapPost("/logout", async (HttpContext context) => { await context.SignOutAsync(); return Results.NoContent(); });
api.MapGet("/projects", async (Store db, ClaimsPrincipal user) => await db.Projects
    .Where(p => user.IsInRole("admin") || p.Owner == user.Identity!.Name).OrderBy(p => p.Name).ToListAsync());
api.MapPost("/projects", async (CreateProject input, Store db, ClaimsPrincipal user) =>
{
    if (string.IsNullOrWhiteSpace(input.Name) || input.Name.Length > 200 || input.Barcode is null || input.Barcode.Length > 128 ||
        input.Mode is not ("quick" or "spin24" or "spin36" or "mesh")) return Results.BadRequest();
    var project = new Project(Guid.NewGuid(), user.Identity!.Name!, input.Name.Trim(), input.Barcode.Trim(), input.Mode);
    db.Projects.Add(project);
    await db.SaveChangesAsync();
    return Results.Ok(project);
});

var projects = api.MapGroup("/projects/{projectId:guid}");
projects.AddEndpointFilter(async (invocation, next) =>
{
    var context = invocation.HttpContext;
    var id = Guid.Parse((string)context.Request.RouteValues["projectId"]!);
    var db = context.RequestServices.GetRequiredService<Store>();
    var project = await db.Projects.FindAsync(id);
    if (project is null || (!context.User.IsInRole("admin") && project.Owner != context.User.Identity!.Name))
        return Results.NotFound();
    context.Items["project"] = project;
    return await next(invocation);
});
projects.MapPut("", async (EditProject input, Store db, HttpContext context) =>
{
    if (!context.User.IsInRole("admin")) return Results.Forbid();
    if (string.IsNullOrWhiteSpace(input.Name) || input.Name.Length > 200 || input.Barcode is null || input.Barcode.Length > 128)
        return Results.BadRequest();
    var project = (Project)context.Items["project"]!;
    project.Name = input.Name.Trim();
    project.Barcode = input.Barcode.Trim();
    await db.SaveChangesAsync();
    return Results.Ok(project);
});
projects.MapGet("/photos", async (Guid projectId, Store db) => await db.Photos.Where(p => p.ProjectId == projectId).OrderBy(p => p.Slot).ToListAsync());
projects.MapPut("/photos/{photoId:guid}", async (Guid projectId, Guid photoId, CreatePhoto input, Store db, Paths paths) =>
{
    if (input.Slot is < 0 or > 71 || input.Size is < 1 or > 30_000_000 ||
        input.OriginalName is null || input.OriginalName.Length > 200) return Results.BadRequest();
    await paths.UploadLock.WaitAsync();
    try
    {
        var photo = await db.Photos.FindAsync(photoId);
        if (photo is null)
        {
            photo = new Photo(photoId, projectId, input.Slot, input.Size, input.OriginalName);
            db.Photos.Add(photo);
            await db.SaveChangesAsync();
        }
        if (photo.ProjectId != projectId) return Results.NotFound();
        if (photo.Size != input.Size || photo.Slot != input.Slot) return Results.Conflict();
        var offset = paths.Length(photo);
        if (offset == photo.Size && !photo.Complete)
        {
            photo.Complete = true;
            await db.SaveChangesAsync();
        }
        return Results.Ok(new { offset, photo.Complete });
    }
    finally { paths.UploadLock.Release(); }
});
projects.MapPatch("/photos/{photoId:guid}", async (Guid projectId, Guid photoId, long offset, HttpRequest request, Store db, Paths paths) =>
{
    if (request.ContentLength is not (>= 1 and <= 1_048_576)) return Results.BadRequest();
    using var chunk = new MemoryStream();
    await request.Body.CopyToAsync(chunk, request.HttpContext.RequestAborted);
    if (chunk.Length != request.ContentLength) return Results.BadRequest();
    await paths.UploadLock.WaitAsync();
    try
    {
        var photo = await db.Photos.FindAsync(photoId);
        if (photo is null || photo.ProjectId != projectId) return Results.NotFound();
        var current = paths.Length(photo);
        if (offset != current || photo.Complete || chunk.Length > photo.Size - current)
            return Results.Conflict(new { offset = current, photo.Complete });

        var file = paths.Original(photo);
        Directory.CreateDirectory(Path.GetDirectoryName(file)!);
        await using (var stream = new FileStream(file, FileMode.OpenOrCreate, FileAccess.Write, FileShare.Read))
        {
            stream.Position = current;
            await stream.WriteAsync(chunk.ToArray());
            stream.Flush(flushToDisk: true);
        }
        var length = current + chunk.Length;
        if (length == photo.Size)
        {
            photo.Complete = true;
            await db.SaveChangesAsync();
        }
        return Results.Ok(new { offset = length, photo.Complete });
    }
    finally { paths.UploadLock.Release(); }
});
projects.MapPut("/photos/{photoId:guid}/price-tag", async (Guid projectId, Guid photoId, int[] rectangle, Store db) =>
{
    if (rectangle is null || (rectangle.Length != 0 && (rectangle.Length != 4 || rectangle.Any(x => x < 0) ||
        rectangle[2] == 0 || rectangle[3] == 0))) return Results.BadRequest();
    var photo = await db.Photos.FindAsync(photoId);
    if (photo is null || !photo.Complete || photo.ProjectId != projectId) return Results.NotFound();
    photo.PriceTag = rectangle.Length == 0 ? null : rectangle;
    await db.SaveChangesAsync();
    return Results.NoContent();
});
projects.MapGet("/photos/{photoId:guid}/original", async (Guid projectId, Guid photoId, bool? download, Store db, Paths paths, HttpContext context) =>
{
    var photo = await db.Photos.FindAsync(photoId);
    if (photo is null || !photo.Complete || photo.ProjectId != projectId || !File.Exists(paths.Original(photo))) return Results.NotFound();
    var location = paths.Original(photo);
    using var probe = File.OpenRead(location);
    var signature = new byte[12];
    var length = await probe.ReadAsync(signature);
    var mime = length >= 3 && signature[0] == 0xFF && signature[1] == 0xD8 && signature[2] == 0xFF ? "image/jpeg"
        : length >= 8 && signature.AsSpan(0, 8).SequenceEqual(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 }) ? "image/png"
        : length >= 12 && signature.AsSpan(0, 4).SequenceEqual("RIFF"u8) && signature.AsSpan(8, 4).SequenceEqual("WEBP"u8) ? "image/webp"
        : "application/octet-stream";
    context.Response.Headers["X-Content-Type-Options"] = "nosniff";
    return Results.File(location, mime, download == false ? null : photo.OriginalName, enableRangeProcessing: true);
});
projects.MapGet("/defects", async (Guid projectId, Store db) => await db.Defects.Where(d => d.ProjectId == projectId).ToListAsync());
projects.MapPost("/defects", async (Guid projectId, MarkDefect input, Store db) =>
{
    if (input.X is < 0 or > 1 || input.Y is < 0 or > 1 || string.IsNullOrWhiteSpace(input.Note) || input.Note.Length > 1000)
        return Results.BadRequest();
    var photo = await db.Photos.FindAsync(input.PhotoId);
    if (photo is null || !photo.Complete || photo.ProjectId != projectId) return Results.NotFound();
    var defect = new Defect(Guid.NewGuid(), projectId, input.PhotoId, input.X, input.Y, input.Note);
    db.Defects.Add(defect);
    await db.SaveChangesAsync();
    return Results.Ok(defect);
});
projects.MapGet("/jobs", async (Guid projectId, Store db) => await db.Jobs.Where(j => j.ProjectId == projectId)
    .OrderByDescending(j => j.Version).Select(j => new { j.Id, j.Version, j.Status, j.Progress, j.Error }).ToListAsync());
projects.MapPost("/jobs", async (Guid projectId, CreateJob input, Store db, Paths paths, HttpContext context) =>
{
    if (input.PhotoIds is null || input.PhotoIds.Length is < 1 or > 72) return Results.BadRequest();
    var project = (Project)context.Items["project"]!;
    var photos = await db.Photos.Where(p => p.ProjectId == projectId && p.Complete && input.PhotoIds.Contains(p.Id))
        .OrderBy(p => p.Slot).ToListAsync();
    var target = project.Mode switch { "spin24" => 24, "spin36" => 36, "mesh" => 72, _ => photos.Count };
    if (photos.Count != input.PhotoIds.Length || photos.Count != target ||
        !photos.Select(p => p.Slot).SequenceEqual(Enumerable.Range(0, target))) return Results.BadRequest("Incomplete capture sequence.");
    await paths.JobLock.WaitAsync();
    try
    {
        var version = 1 + (await db.Jobs.Where(j => j.ProjectId == projectId).MaxAsync(j => (int?)j.Version) ?? 0);
        var manifest = JsonSerializer.Serialize(new { mode = project.Mode, photos = photos.Select(p => new { p.Slot, photoId = p.Id, p.PriceTag, path = paths.Original(p) }) },
            new JsonSerializerOptions(JsonSerializerDefaults.Web));
        var job = new Job(Guid.NewGuid(), projectId, version, project.Mode, manifest);
        db.Jobs.Add(job);
        await db.SaveChangesAsync();
        return Results.Ok(new { job.Id, job.Version, job.Status });
    }
    finally { paths.JobLock.Release(); }
});
projects.MapGet("/jobs/{jobId:guid}/sources", async (Guid projectId, Guid jobId, Store db) =>
{
    var job = await db.Jobs.FindAsync(jobId);
    if (job?.ProjectId != projectId || job.Status != "done") return Results.NotFound();
    using var manifest = JsonDocument.Parse(job.Manifest);
    var sources = manifest.RootElement.GetProperty("photos").EnumerateArray()
        .Select((photo, index) => new {
            file = $"{index:000}.jpg",
            photoId = photo.TryGetProperty("photoId", out var id) ? id.GetGuid() : (Guid?)null
        }).Where(source => source.photoId is not null).ToArray();
    return Results.Ok(sources);
});
projects.MapGet("/jobs/{jobId:guid}/files", async (Guid projectId, Guid jobId, Store db, Paths paths) =>
{
    var job = await db.Jobs.FindAsync(jobId);
    if (job?.ProjectId != projectId || job.Status != "done") return Results.NotFound();
    return Results.Ok(Directory.GetFiles(paths.Output(jobId)).Select(Path.GetFileName).Order().ToArray());
});
projects.MapGet("/jobs/{jobId:guid}/files/{name}", async (Guid projectId, Guid jobId, string name, bool? download, Store db, Paths paths, HttpContext context) =>
{
    var job = await db.Jobs.FindAsync(jobId);
    if (job?.ProjectId != projectId || job.Status != "done" || !System.Text.RegularExpressions.Regex.IsMatch(name,
        @"\A(?:[0-9]{3}\.(?:jpg|png|webp)|rotation\.(?:mp4|gif)|model\.glb|model-viewer\.(?:min\.js|LICENSE)|viewer\.html|product\.zip)\z")) return Results.NotFound();
    var file = Path.Combine(paths.Output(jobId), name);
    if (!File.Exists(file)) return Results.NotFound();
    context.Response.Headers["X-Content-Type-Options"] = "nosniff";
    var types = new FileExtensionContentTypeProvider();
    var mime = name == "model.glb" ? "model/gltf-binary"
        : types.TryGetContentType(name, out var type) ? type : "application/octet-stream";
    return Results.File(file, mime, download == true ? name : null, enableRangeProcessing: true);
});
app.Run();
