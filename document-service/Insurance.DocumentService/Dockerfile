# Stage 1: publish with the full SDK
FROM mcr.microsoft.com/dotnet/sdk:10.0 AS build
WORKDIR /app
COPY Insurance.DocumentService.csproj .
RUN dotnet restore
COPY . .
RUN dotnet publish -c Release -o /out

# Stage 2: run it with just the ASP.NET Core runtime (much smaller final image)
FROM mcr.microsoft.com/dotnet/aspnet:10.0
WORKDIR /app
COPY --from=build /out .
# launchSettings.json's applicationUrl only applies to `dotnet run` - the published app
# needs to be told explicitly which address/port to bind to inside the container.
ENV ASPNETCORE_URLS=http://+:8084
EXPOSE 8084
ENTRYPOINT ["dotnet", "Insurance.DocumentService.dll"]
